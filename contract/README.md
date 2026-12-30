# Contrato

Lo que servidor, web y Android tienen que entender igual. La fuente es `src/`; para quien no lee TypeScript, `generated/` dice lo mismo en JSON (`npm run generate` en la raíz; una prueba falla si está atrasado).

| Archivo | Contiene |
|---|---|
| `generated/routes.json` | Todas las rutas: método, sesión que piden, si exigen huella, y el nombre de los esquemas |
| `generated/schemas.json` | Los esquemas (JSON Schema 2020-12): peticiones, respuestas, avisos y eventos |
| `generated/states.json` | Los 15 estados, sus transiciones (`transitions`), las de una alarma repetida (`repeat_transitions`) y cuáles pueden volver a sonar (`may_ring_again`) |
| `generated/limits.json` | Límites, valores iniciales del permiso y códigos de error |
| `vectors/*.json` | Casos que Kotlin y TypeScript deben resolver igual. Cada archivo explica cómo se lee en `about` |

El celular de referencia es `tools/src/phone.ts`: cumple este documento y las pruebas lo usan.

## Reglas generales
- HTTPS con JSON. Instantes en milisegundos UTC. Identificadores en hexadecimal.
- Las peticiones no admiten campos desconocidos. **En las respuestas y avisos, ignora los que no conozcas.**
- Error: `{ "error": "<código>" }`. Con `429` y `503` viene `retry-after` en segundos. Puede ser de **horas**: hay un tope diario por cuenta (D48) que se renueva a medianoche UTC. No reintentes en bucle; dilo («Hoy ya no se puede; vuelve a intentarlo mañana»). Nunca afecta a eventos, `sync`, cancelar, rechazar, saltar, pausar, revocar, bloquear, cortar todo ni a lo aprobado con huella.
- **Android:** `authorization: Bearer <token>`. **Web:** cookie `HttpOnly` que pone el servidor; nunca ve su token, y debe pedir desde su propio origen.
- `now`: «despertar ahora». `at`: «a una hora», en fecha y hora local de **quien recibe**.
- Solo suena un celular por persona: el último Android que entró (`me.ringer`).

## Lo que hace el celular

### 1. Al recibir un aviso de FCM (`data.type`)
| Tipo | Qué hacer |
|---|---|
| `alarm` | Guardar, programar y confirmar (punto 2). Trae todo para sonar; no trae nombre ni texto |
| `remove` | Borrarla, callarla si suena y enviar `cancelled`. Si no la tenías, guarda la marca y envía `cancelled` igual |
| `sync` | Pedir `GET /v1/sync` |
| `status`, `notice` | Para quien despierta (y avisos a quien recibe): mostrar la notificación |

Pide también `sync` si `has_text` es `1`, si `seq` salta más de uno, en `onDeletedMessages`, al abrir la app, al volver la red, al reiniciar y cada 6 horas. Que un aviso no llegue es normal: `sync` lo recupera.

### 2. Al llegar una alarma, por aviso o por `sync`
1. Si ya tienes ese `alarm` con `rev` igual o mayor, ignórala. Los identificadores terminados o borrados se recuerdan hasta pasado su `expires_at`, para que un aviso atrasado no la reviva.
2. Comprueba el permiso con **tu copia** (`vectors/permission.json`). Si no se cumple y la alarma llegó en un aviso, **sincroniza una vez antes de rechazar** (cuadro «Tu copia puede ir atrasada»). Si sigue sin cumplirse, envía `refused` y no suena.
3. Si **te llega** cuando ya pasó `expires_at`, envía `refused` con `expired`. Nunca suena tarde.
4. En este orden: **guardar en disco, programar en el sistema, notificar, enviar `stored`**. Si algo falla antes, no lo envíes.
5. Justo antes de sonar, repite la comprobación del paso 2 **solo con tu copia, sin red**: sonar no espera a nadie. Si llegas tarde, mira el cuadro de abajo.
6. **Texto:** se entrega una sola vez. `has_text: true` con `text: null` significa «ya te lo di»: conserva el que tienes, aunque suba `rev` (pasa al aceptar una alarma o al cambiarle solo la hora). Con `has_text: false`, bórralo. Si no lo tienes (celular nuevo), suena sin texto.

**Tu copia puede ir atrasada (D60).** El aviso de la alarma y el del permiso salen casi a la vez y pueden llegar en cualquier orden; pasa si te despiertan nada más confirmar el vínculo, reanudar o ampliar el horario.
- Mientras preguntas, la alarma está **en duda**: ni la guardas, ni la programas, ni suena, ni envías ningún evento. Si ya tenías una versión anterior, esa sigue como estaba. Si el proceso muere, no pasa nada: el servidor la reenvía.
- Envía antes tus restricciones en cola, como en todo `sync`: mandan sobre la respuesta.
- Solo vale una respuesta con `seq` **igual o mayor que el del aviso**. Una petición que ya iba en camino no sabe nada de la alarma: vuelve a preguntar.
- Con esa respuesta, decide lo que diga su `incoming` con los permisos que trae. Si la alarma ya no está, olvídala sin enviar nada. Si está y no se cumple, `refused`.
- Sin red, con error o si tarda más de unos 8 segundos (el aviso de FCM da poco tiempo de proceso): `refused`. **Nunca suena sin permiso.**
- Vale para cualquier motivo de permiso (sin permiso, en pausa, fuera de horario, suspendido, vencido), no para `expired`. Lo que llega por `sync` ya trae los permisos del mismo instante: decide sin volver a preguntar.

El permiso no viaja en el aviso ni el servidor retiene la alarma hasta que lo apliques: lo primero abriría una segunda vía para ampliar permisos, y lo segundo retrasaría o perdería un «despertar ahora» si falla ese `sync`.

**Qué limita `expires_at`: solo el primer inicio.** Es la hora más 10 minutos (en «ahora», la creación más 10 minutos).

| Caso | Qué hacer |
|---|---|
| Empezó a tiempo y sigue en rondas o en la segunda comprobación | Continúa hasta el final, aunque `expires_at` ya haya pasado. Puede durar 36 minutos |
| Estaba guardada y el celular estaba apagado a su hora; se enciende **antes** de `expires_at` | Suena al encender |
| Lo mismo, pero se enciende **después** | No suena: `not_rung` con `powered_off`. No es `refused` ni `expired`, porque sí la habías guardado |
| Llega por primera vez después de `expires_at` | `refused` con `expired` |

Un permiso `idle_90d` se renueva al usarse: al recibir `alarm`, alarga tu copia a `server_time` + 90 días si aún no había vencido.

### 3. Eventos (`POST /v1/events`)
| Evento | Cuándo exactamente |
|---|---|
| `stored` | Ya está en disco **y** programada. `scheduled_for`: el instante real. Se repite si cambia, por ejemplo al viajar |
| `ringing` | El audio ya se reproduce. `until`: fin de esta ronda |
| `round_ended` | Silencio entre rondas. `until`: cuándo vuelve a sonar |
| `stopped` | Tocó «Apagar» **o «Silenciar»** |
| `awake` | Tocó «Ya estoy despierto» |
| `no_answer` | Terminaron las rondas |
| `not_rung` | No pudo sonar, con `reason` |
| `refused` | Tu comprobación dijo que no, con `reason` |
| `cancelled` | Ya no está y no sonará |

- `n` es un contador por alarma (1, 2, 3…) guardado en disco: **él da el orden, no el reloj** (primero `rev`, luego `n`). `event_id` es único y se conserva al reenviar.
- Van primero a una cola en disco. Se borran cuando la respuesta los nombra en `taken`. Se pueden reenviar siempre.
- Los motivos (`reason`) nunca llegan a quien despierta.
- Después de `stopped` faltan las segundas comprobaciones: la alarma **no ha terminado** y sus eventos siguen.
- **D29:** «Silenciar a Ana hasta mañana» envía el mismo `stopped`, sin ningún otro evento, y luego `POST /v1/links/:person/pause`. No hay campo que los distinga, y no debe haberlo.

### Callar lo que ya suena (D44)
Al aplicar un `sync`, si está sonando, en pausa entre rondas o esperando la segunda comprobación una alarma de alguien que **ya no tiene permiso, o que está en pausa ahora** (esa persona o todas), cállala, anula la comprobación y envía `stopped`. Es lo mismo que tocar «Silenciar», aunque lo hayan hecho desde la web.
- **No** la callan: un horario más estrecho, el fin del permiso ni un permiso suspendido (`suspended`). Nadie pidió silencio; solo impiden que empiecen otras.
- Las propias (`from` eres tú) no se callan.
- Un `remove` calla siempre, y se responde `cancelled` con el `rev` del `remove` **aunque la alarma ya hubiera terminado aquí**: quien la canceló espera esa respuesta.

### Pausas sin internet
Una pausa con fin descarta solo las alarmas de una vez **anteriores a ese fin**; las posteriores se conservan y suenan. Sin fin, descarta todas. Revocar o bloquear las descarta todas. El servidor hace lo mismo cuando recibe la orden.

### 4. Sincronizar
`GET /v1/sync?applied=N` devuelve el estado **completo**. Orden: enviar eventos pendientes, enviar restricciones hechas sin internet, pedir `sync`.
- `incoming` es la lista entera. Según `action`: `ring`, `ask` (mostrar y esperar respuesta) o `remove`. Una alarma guardada que no aparezca se borra y se confirma con `cancelled`, salvo que haya llegado con un `seq` mayor que el de esta respuesta o que ya haya empezado.
- Ignora una respuesta con `seq` menor que el último aplicado.
- Al terminar de escribir en disco, confirma `applied` con ese `seq` en `POST /v1/events`, aunque no haya eventos. Hasta entonces el servidor sigue avisando y conserva el texto; después lo borra. **El texto solo se entrega antes de esa confirmación: guárdalo antes.**
- `401`: la sesión se cerró, quizá desde la web (D43). Calla y borra las alarmas de otros, también la que suene, y los permisos. Conserva las propias del celular. No hay a quién enviar eventos.
- Sin internet, las restricciones se aplican al instante y quedan en cola. Mientras haya alguna en cola, no reemplaces los permisos con los del servidor.

### 5. Reloj
`server_time` menos tu reloj es el desfase; se calcula **solo con respuestas HTTPS**, porque un aviso puede llegar horas tarde. Suma el desfase para programar y para `at`.

La hora local que no existe por cambio de horario pasa al primer instante válido, y la repetida es la primera (`vectors/zones.json`; `atZone` de Java no hace lo primero). Si cambias de zona, envía `PUT /v1/devices/me` con `zone`, recalcula y repite `stored`.

## Alarmas propias
- Las creadas **en el celular** no salen de él: no hay ruta para ellas, ni tope, ni copia en el servidor.
- Las que uno se pone **desde la web** usan `POST /v1/alarms` con uno mismo en `to`: máximo 5 pendientes (D47).
- Un grupo guardado es solo un atajo: `to` lleva a las personas, una por una.

## Alarmas repetidas por un amigo (D50)
Al crear, `kind: "at"` con `repeat: { "weekdays": [1, 3, 5] }` (1 = lunes, 7 = domingo, en orden). `date` es el primer día que cuenta, no tiene que ser uno de la semana elegida.

**En el celular que recibe:**
- Llega siempre como `ask`, también dentro del horario y también si te la pusiste tú desde la web. Aceptar exige huella.
- `at` es solo la primera vez, y `expires_at` el fin de la repetición (30 días desde que se creó). Las siguientes las calculas tú, sin red: `vectors/repeat.json`. Cada día tiene su propio límite de 10 minutos para empezar.
- Manda la hora de pared: con un cambio de horario se mueve el instante, y al viajar vale la zona nueva.
- **Envía solo `stored` (una vez por `rev`), `refused` y `cancelled`.** Nunca `ringing`, `stopped`, `awake`, `no_answer` ni `not_rung`: el resultado de un día se queda en el historial del celular. Si los envías, el servidor los descarta.
- Una pausa no la borra: no suenan los días que caen dentro y luego sigue. Revocar, bloquear o rechazar sí la borra. Callarla hoy no quita la de mañana.
- **Saltar solo la próxima:** `PUT /v1/incoming/:alarm/skip` con `{ "date": "2027-01-04" }`, el día local de la próxima vez. Funciona sin red (aplícalo y ponlo en cola). `{ "date": null }` lo deshace y pide huella. Un día que ya pasó no hace nada; uno posterior a la próxima da `409 conflict`.
- `skip` puede cambiar en `sync` **sin que suba `rev`**: recalcula la próxima, salvo que tengas órdenes en cola.
- Al terminar los 30 días, se borra sola y sin evento.

**Para quien la pone** (`outgoing.repeat = { weekdays, until }`):
- Solo hay ocho estados posibles: `sent`, `late`, `awaiting_approval`, `stored`, `unavailable`, `cancel_pending`, `cancelled`, `not_delivered`. Con `repeat`, `stored` se lee «Programada», no «Lista en su celular».
- `unavailable` («No disponible ahora») **no es final**: vuelve a `stored` si solo era una pausa. No se dice cuál es.
- Ese cambio se ve cuando lo eligió **quien recibe** (D57, más abajo): por defecto, a las 21:00 de su zona o 2 horas antes de la próxima vez, lo primero que llegue. Por eso la lista puede decir «Programada» unas horas después de una revocación; el celular deja de sonar en cuanto recibe la orden, o al instante si se dio en él.
- Todas llevan **siempre** la nota «Si deja de estar disponible, puede tardar unas horas en verse aquí». No hay campo que diga qué eligió el otro, ni debe intentarse deducir.
- No se le dice que el otro saltó un día.
- Se edita solo mientras espera respuesta. Aceptada, da `409 needs_acceptance`: hay que cancelarla y poner otra. Una que no se repite no puede pasar a repetirse, ni al revés (`bad_request`).
- Cada día de la repetición cuenta para los límites (`limit_reached`, `too_close`).
- Aviso `repeat_ending` 3 días antes del fin. Para seguir, hay que crear otra y que la acepten.

**Cuándo se entera (D57):** `me.repeat_changes` es un ajuste de quien recibe, uno para todos sus amigos. Llega en `sync` al celular y a la web, y se cambia con `PATCH /v1/me`.

| Valor | Qué pasa con `stored` ↔ `unavailable` y su aviso |
|---|---|
| `later` (de serie) | Esperan a las 21:00 o a 2 horas antes de la próxima vez |
| `at_once` | Salen al momento |

- Vale igual para pausar, revocar, bloquear y rechazar. En ninguno se dice el resultado de un día ni que se saltó uno.
- **Pasar a `at_once` pide huella en el celular que suena; volver a `later`, no.** Es el criterio de todo lo demás: ampliar lo que otros obtienen de ti exige al dueño presente, y reducirlo nunca. Al momento, el amigo sabe a qué hora decidiste, y si es justo después de sonar, casi qué pasó. Con una sesión web robada no debe poder abrirse. Desde la web: `later` siempre; `at_once` da `phone_only`, así que muéstralo y di «Cámbialo en tu celular».
- Cambiarlo con un anuncio pendiente no lo adelanta: ese sale a su hora, aunque entre tanto pases de pausar a revocar. El ajuste vale para lo que se decida después.
- Al elegir, avisa de lo que comparte: un cambio fuera de esas horas deja ver, por sí solo, que se avisa al momento.
- Necesita red. No cambia nada de cómo suena, así que no se avisa al celular: lo ve en su siguiente `sync`, que ya pide al abrir la app.

## Estados
Se calculan a partir del **conjunto** de eventos: en cualquier orden y con repetidos, el resultado es el mismo (`vectors/states.json`). Solo los calcula el servidor; las aplicaciones los muestran. Los marcados `inferred` son los únicos que no salen de un evento. Un estado `finished` aún puede cambiar si el celular habla después.

`late` pasa a `not_delivered` a los 10 minutos si nunca hubo `stored`. Si lo hubo, es `unconfirmed`: pudo sonar.

## Quien despierta
- `POST /v1/alarms` con `request_id` propio: repetir la misma petición no crea otra. Devuelve, por persona, el estado **de ahora**, no el de la primera vez (D62). Lo que ya no está en la lista (2 horas después de terminar) viene con `alarm: null` y `unavailable`. Se recuerda 24 horas; con otro cuerpo, `409 conflict`.
- `reason` solo aparece con lo que ya puede ver en la ficha (`outside_schedule`, `limit_reached`, `too_soon`, `too_close`, `in_past`). Pausa, bloqueo, revocación, caducidad, límite global y celular sin permisos dan lo mismo: `unavailable` con `reason: null`.
- `they_allow` **no cambia** cuando el otro pausa, revoca, bloquea o deja caducar. La ficha (`/card`) tampoco.
- Editar lleva `base_rev`; con uno viejo, `409 conflict` y la versión actual. Hasta que el celular confirme vuelve a `sent`: si no llega, sonará a la hora anterior.
- Cancelar da `cancel_pending` hasta que el celular confirma. Si estaba sonando, sigue en `ringing` hasta que se calle: no digas «Cancelada» antes.
- **Se puede cancelar tras `stopped` y `unconfirmed`** (D46), porque aún puede volver a sonar, hasta una hora después de `expires_at`. Muestra «Cancelar» en los estados de `may_ring_again` y en los no terminados. Si ya no puede sonar, `409 finished`. La respuesta es la misma si el otro la apagó o la silenció; no intentes deducirlo.
- **«Despertar ahora» sin red falla en el acto y no se guarda en cola:** sonaría cuando ya nadie lo espera. Di que no se envió. Si la petición salió y no llegó respuesta, repítela con el mismo `request_id`, solo mientras la persona sigue ahí.
- Tras «Ya estoy despierto», «despertar ahora» da `unavailable` durante 30 minutos, a cualquiera (D45). Las alarmas a una hora no: permitiría averiguar cuándo se despertó.
- `GET /v1/live` es un WebSocket: `outgoing` trae la alarma cambiada; `sync` pide volver a sincronizar. Cada `ping` recibe `pong`. Al reconectar, sincroniza. El cierre `4001` significa sesión cerrada.

## Vincular
1. Ana: `POST /v1/invites` da tres secretos de una sola invitación: QR (10 min, renovable), código (1 h) y enlace (24 h).
2. Beto: `/v1/invites/open` solo mira. `/v1/invites/accept` lleva lo que él permite (`grant`, o `null`) y le devuelve `match`, un número de dos cifras.
3. Ana ve tres números en `match_options`, elige el que Beto le dice y confirma con lo que permite ella. Un número equivocado anula todo. **Nada está activo hasta aquí.**

Los secretos de amigo empiezan por `f_` (o son `XXXX-XXXX`) y los de sesión por `d_`. En el lector equivocado, `wrong_code_kind`.

**Formato exacto (D61)**, con casos en `vectors/links.json`:

| Qué | Texto |
|---|---|
| Enlace para invitar (24 h) | `https://<web>/i#f_<22 caracteres>`, con `link.secret` |
| QR para invitar (10 min) | El mismo enlace, con `qr.secret`: así lo lee también la cámara de siempre |
| Código para dictar (1 h) | `XXXX-XXXX`, con `code.secret` |
| QR para abrir la cuenta en otro aparato (5 min) | **Solo** `d_<22 caracteres>`, sin enlace: fuera de la app no abre nada |

- El secreto va tras `#`, que el navegador no envía. No lo pases a `?`, ni a registros, ni a analíticas, y bórralo de la dirección al leerlo.
- Ruta `/i`, sin barra final. La app la abre con App Links (`Intent.data.fragment` trae el secreto) y también desde su lector de QR y pegando el enlace.
- Al servidor va solo el secreto, nunca el enlace. El dominio del enlace no decide nada: la app habla siempre con su propio servidor.
- Abrirlo solo mira (`/v1/invites/open`); aceptar es otro toque.
- Para que Android verifique el dominio falta publicar `/.well-known/assetlinks.json` con la huella del certificado de firma. Mientras no exista, esa dirección devuelve la página.

**Desbloquear** (`DELETE /v1/blocks/:person`): con celular, desde él y con huella; desde la web, `phone_only`. Una cuenta sin celular puede hacerlo desde la web (D63), salvo durante las 24 horas siguientes a que le cerraran la sesión del celular desde otro sitio.

**Abrir la cuenta en una web o en otro celular:** el aparato nuevo pide `/v1/logins`, muestra `code` como QR y consulta `/v1/logins/claim` cada 2 segundos; el celular mira (`inspect`) y aprueba (`approve`, con huella). Entrar en otro Android suspende lo que esa cuenta podía hacer a otros hasta que cada uno toque «Sí, es Ana» (`trust`).

## Aprobar con huella o PIN (S3)
Al crear la cuenta, el celular genera en Keystore una clave EC P-256 (`SHA256withECDSA`) con `setUserAuthenticationRequired(true)`, y envía su parte pública (`publicKey.encoded` en base64). Desde API 30, `setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG or AUTH_DEVICE_CREDENTIAL)`. En API 28 y 29, una clave de uso único solo admite huella; para aceptar PIN hay que dar unos segundos de validez.

Para aprobar:
1. `POST /v1/approvals` da `nonce`: sirve una vez, 2 minutos.
2. Se firma este texto, unido con `\n` y sin salto final: `wake/approval/1`, método, ruta sin `?`, persona, aparato, `nonce`, SHA-256 en hexadecimal del cuerpo exacto (vacío si no hay).
3. Se envía la petición con `x-approval: <nonce>.<firma DER en base64url sin relleno>`. Comprueba tu código con `vectors/approval.json`.

`routes.json` dice dónde (y una cuenta sin celular no la necesita para abrir otra sesión, borrarse ni desbloquear): `always`, o `widening` (solo si permite más que antes; reducir nunca la pide). Sin ella, `approval_required`; desde una web, `phone_only`.

**Garantiza:** que la petición exacta la firmó la clave de ese celular, una vez y hace menos de 2 minutos. Con solo el token de sesión robado, o desde una web, no se puede ampliar nada.

**Cambiar la clave** (cuando el sistema invalida la que había): la que reemplaza a otra tarda 24 horas en valer, y mientras tanto no se puede ampliar ni aceptar nada: `approval_invalid`, aunque la firma sea correcta. La respuesta trae `works_from`. El servidor **no avisa** del cambio al dueño ni a nadie: la app debe decirlo en ese celular («Podrás dar permisos mañana a las 10:40»). La primera clave de un celular que no tenía vale desde el momento.

**No garantiza:**
- Que el dedo sea del dueño: vale cualquier huella o PIN registrados en el celular.
- Que la clave pida huella de verdad. El servidor se fía de la app al registrarla; una app modificada o un celular con root podrían dar otra. Demostrarlo exige la atestación de Keystore, que queda para antes de publicar.
- Nada en un celular sin bloqueo de pantalla: ahí no se puede crear la clave (`approval_key: null`) y no se puede ampliar ni aceptar permisos. La app debe pedir que se active.

## Reservado
- **Voz:** `voice` al crear; hoy solo `null`.
- **Passkeys:** las rutas `/v1/passkeys/*` están apartadas y responden `404`.
