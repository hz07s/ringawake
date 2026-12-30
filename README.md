# RingAwake

Una persona autoriza a otra a crearle alarmas, y suenan en su celular. Nació para un caso concreto: un amigo tiene una exposición, no contesta y puede seguir durmiendo.

La alarma se pone desde otro Android o desde una web, para ese momento o para una hora. Quien la pone ve lo que el celular va confirmando: si llegó, si está sonando, si la apagó y si confirmó que despertó.

![Alarmas, nueva alarma, amigos y diagnóstico](docs/diseno/app/1-claro.png)
![Seguimiento, pantalla de alarma y permiso de un amigo](docs/diseno/app/2-oscuro-y-alarma.png)

## Estado
En desarrollo (0.1.1). Funciona en local y en emuladores de Android. **Todavía no hay un servidor publicado ni una versión para descargar**, y falta probarla en celulares reales y con Firebase real. No la uses como única alarma.

## Qué hace
- **Despertar ahora** o a una hora, a una persona o a un grupo, con un mensaje.
- **Permisos por persona:** horario, si puede despertar al momento, si sus alarmas suenan solas o hay que aceptarlas, y cuánto dura. Se retiran al instante, también sin conexión.
- **Segunda comprobación:** apagarla no es despertar. Si no tocas «Ya desperté», pregunta a los 5 minutos y vuelve a sonar.
- **Alarmas propias**, sin cuenta y sin red: repetir por días, saltar solo la próxima, posponer, volumen gradual y siesta.
- **«¿Puede sonar?»** revisa los ajustes del celular que impiden sonar y lleva a cada uno, con guía según la marca.

## Principios
1. Nunca un fallo silencioso: ningún estado afirma algo que el celular no confirmó.
2. Manda quien recibe. Apagar es siempre un toque y no espera a la red.
3. No sirve para vigilar: quien despierta ve lo justo sobre la otra persona.

## Cómo está hecho
| Carpeta | Contiene |
|---|---|
| [`contract/`](contract/README.md) | Protocolo: esquemas en Zod, tabla de estados y vectores que prueban las tres partes |
| [`server/`](docs/servidor.md) | Cloudflare Workers con un Durable Object por persona. La misma lógica corre en Node |
| [`web/`](docs/web.md) | React y TypeScript, para despertar a otros desde un navegador |
| [`android/`](docs/android.md) | Kotlin y Compose, Android 9 o posterior. El motor que decide si algo suena no depende de Android ni de la red |
| `tools/` | Celular y Firebase simulados, y recorridos de prueba |

Las decisiones y sus motivos están en [`docs/decisiones.md`](docs/decisiones.md).

## Probarlo en local
Con Node 24 o posterior, sin crear ninguna cuenta:
```
npm install
npm run dev      servidor y Firebase simulado
npm run web      la web en http://localhost:5173
```
Para tener un amigo que suene, crea una invitación en la web y pasa su código: `npm run dev -- --friend XXXX-XXXX`.

La app de Android se compila desde `android/` con `./gradlew :app:assembleDebug` y el SDK 37.

## Pruebas
| Parte | Cantidad | Comando |
|---|---|---|
| Servidor y contrato | 395 | `npm test` |
| Lógica de la web | 40 | `npm run web:test` |
| Recorridos en Chrome, con accesibilidad | 38 | `npm run web:e2e` |
| Android | 268 | `./gradlew test` en `android/` |

`npm run test:long` inventa historias al azar con pérdidas de red, reinicios, relojes mal puestos y caídas del servidor, y comprueba que ningún estado diga algo que no pasó. La última tanda fue de 1200.

## Recursos de terceros
Tipografía [Geist](web/public/geist-OFL.txt) (OFL) e iconos [Lucide](android/app/src/main/res/raw/lucide_license.txt) (ISC). Los tonos se generan con [`make_tones.py`](android/ring/tones/make_tones.py).
