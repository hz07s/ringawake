# Servidor: ejecutarlo y probarlo en local

No hace falta ninguna cuenta. Todo escucha en `127.0.0.1`. El protocolo está en `contract/README.md`.

## Empezar
```
npm install
npm run dev          servidor en 8797 y FCM simulado en 8798
npm run walk         recorrido completo en 7 segundos, con su propio servidor en memoria
npm test             todas las pruebas
npm run typecheck
```

`npm run dev` guarda los datos en `server/data` (fuera de git). Para empezar de cero, ciérralo y borra esa carpeta. **Bórrala también si es anterior a las alarmas repetidas (29/12/2026):** cambiaron las tablas y no hay migración, porque aún no hay nada publicado.

**Un amigo simulado.** Crea una invitación en la web y pásale el código o el secreto del enlace:
```
npm run dev -- --friend XXXX-XXXX
```
Escribe el número que hay que elegir para confirmar. Después suena, se apaga a los 10 segundos y dice «Ya estoy despierto» a los 5.

**Desde la web en desarrollo.** El servidor no admite peticiones de otro origen (no hay CORS). La web pide a su misma dirección y Vite lo reenvía: `server: { proxy: { '/v1': { target: 'http://127.0.0.1:8797', ws: true } } }`. `http://localhost:5173` ya está permitido.

**Desde un emulador o un celular.** El emulador llega al servidor por `http://10.0.2.2:8797`. El FCM simulado no entrega nada a una app real: la app debe preguntar por `GET http://10.0.2.2:8798/devices/<push_id>/messages?wait=25` (solo en desarrollo) o usar Firebase de verdad.

## La versión de Cloudflare, también en local
```
npm run walk:worker                      arranca workerd, hace el recorrido, cuenta filas y cierra todo
npm run dev:worker -w @wake/tools        la deja abierta en 8795, con el FCM simulado en 8796
npm run check:worker -w @wake/server     comprueba el paquete sin publicarlo
npm run web:worker                       la página servida por workerd, en el Chrome instalado
```

El Worker sirve también la web desde el mismo origen (`assets` en `server/wrangler.jsonc`): `web/dist`, con los encabezados de `dist/_headers`. Toda dirección que no sea un archivo devuelve la página, para poder recargar dentro, y `/v1` va siempre a la API. Si `web/dist` no existe, los guiones la construyen; si cambias la web, repite `npm run web:build`. `walk:worker` comprueba las dos cosas.

## Variables
| Variable | Para qué |
|---|---|
| `TOKEN_KEY` | Secreto de 32 caracteres o más. Cambiarlo cierra todas las sesiones. En Node, si falta, se crea en `DATA_DIR/token.key` |
| `FCM_SERVICE_ACCOUNT` | Secreto: el JSON de la cuenta de servicio de Firebase. Sin él, ningún celular recibe avisos |
| `ALLOWED_ORIGINS` | Páginas que pueden usarlo, separadas por comas. La web publicada con el mismo Worker no lo necesita |
| `SIGNUPS` | `closed` para no admitir cuentas nuevas |
| `SIGNUPS_PER_DAY`, `SIGNUPS_PER_ADDRESS`, `SIGNUPS_PER_NETWORK` | Cuentas nuevas al día: 200 en total, 10 por dirección, 50 por red |
| `PORT`, `HOST`, `DATA_DIR`, `TRUST_PROXY` | Solo en Node. `TRUST_PROXY=1` únicamente detrás de un proxy propio |

## Cómo está hecho
- **Una base por persona** (un Durable Object, o un archivo SQLite en Node). La de quien recibe es la única que decide; quien despierta guarda una copia para mirar.
- `state.ts`, `permission.ts`, `rules.ts`, `repeat.ts` y `time.ts` son lógica pura. `person.ts`, `receiving.ts`, `sending.ts` y `linking.ts` usan puertos (`core.ts`). `worker.ts` y `node-server.ts` son los adaptadores.
- Lo que va a otra persona pasa por una bandeja de salida ordenada que reintenta. Una caída a mitad no pierde ni duplica nada.
- Un solo despertador por persona sirve para reenvíos, vencimientos, avisos y limpieza.

## Pruebas
| Archivo | Qué comprueba |
|---|---|
| `contract/test`, `server/test/logic.test.ts` | Los vectores, el orden de los eventos, las zonas |
| `permissions`, `linking`, `status` | Los requisitos S, con su número en el nombre |
| `routes` | S31: cada ruta sin sesión, con sesión falsa y con sesión ajena. **Falla si se añade una ruta sin su caso** |
| `simulation` | Historias al azar con pérdidas, repetidos, desorden, relojes mal puestos, reinicios, cambios de celular, viajes, alarmas repetidas, cancelaciones que se cruzan con la creación y caídas del servidor a mitad de una llamada: ningún estado puede afirmar algo que el celular no hizo |
| `http` | HTTP, WebSocket y FCM v1 reales, y reinicio con archivos |
| `review` | Regresiones de la revisión independiente |
| `decisions` | D44 a D49, con el número en el nombre |
| `repeat` | D50: alarmas repetidas por un amigo, y que nada revele el resultado de un día |
| `cost` | Filas escritas, y el tope diario frente al día más pesado |

Con todas las pruebas la simulación usa 60 historias. La larga: `SEQUENCES=3000 npm run test:long`. Si falla, dice la semilla; se repite con `SEED=<n> SEQUENCES=1`. En PowerShell: `$env:SEQUENCES=3000; npm run test:long`.

## Cuánto cuesta
Filas escritas, sumando a las dos personas:

| Caso | Filas |
|---|---|
| Un día sin alarmas | 4 |
| «Despertar ahora» que suena, se apaga y se confirma | 39 |
| «A una hora», lo mismo | 44 |
| «Despertar ahora» a un celular apagado | 57 |
| Repetida por días: ponerla y aceptarla | 28 |
| Repetida por días: cada día, suene o no | 2,8 (incluye el gasto del día sin alarmas) |

Con 2 alarmas al día son unas 46 filas por persona; el informe calculaba 65. El plan gratuito da 100.000 al día, así que alcanza para unas 2.000 personas con ese uso. Se cuentan en `node:sqlite`; en el recorrido, workerd da el mismo número (109) más 48 filas por crear las tablas de las dos cuentas, que se escriben una sola vez. No están medidas las filas de los códigos de vinculación ni de los límites por dirección, que son pocas.

### Tope diario por cuenta (D48)
Son **3.000 filas** por persona y día UTC (`ROWS_PER_DAY` en `server/src/core.ts`). Un día normal son unas 50. El día más pesado medido, 1.332: despertar a 20 amigos a la vez 5 veces, y que cada uno vuelva a sonar dos veces. El tope queda a 60 veces lo normal y a más del doble de lo más pesado, y es el 3 % del plan gratuito: harían falta unas 33 cuentas abusando a la vez para agotarlo.

Al pasarlo, lo no esencial responde `429` hasta la medianoche UTC. Siguen funcionando siempre los eventos del celular, `sync`, cancelar, rechazar, saltar, pausar, revocar, bloquear, cortar todo y lo aprobado con huella. Que otros despierten a esa persona tampoco se corta. Repetir una orden que no cambia nada no escribe.

## Qué garantiza la huella (S3)
Está explicado en `contract/README.md`. En corto: el servidor sabe que la clave de **ese celular** firmó **esa petición exacta**, una vez y hace menos de 2 minutos. No puede saber de quién es el dedo, ni que la clave pida huella de verdad hasta que se añada la atestación de Keystore.

## Lo que no se comprueba aquí
- S18 en tiempo se comprueba contando trabajo, no con reloj: los siete motivos hacen las mismas llamadas entre objetos y escriben las mismas filas. Las lecturas locales varían de 90 a 98, sin medir su efecto en Cloudflare.
- FCM real: tiempos, prioridad rebajada y permiso para arrancar el servicio.
- Que el plan gratuito aguante; solo se cuentan filas, no peticiones ni tiempo de proceso.
- Passkeys: tienen su lugar en el contrato, pero no están hechas. Sin ellas, quien solo usa la web y pierde su sesión pierde la cuenta.
