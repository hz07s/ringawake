# Android: lo que usa la interfaz

Para quien hace `android/app`. La interfaz solo habla con dos objetos y con nadie más: ni con la base de datos, ni con el servidor, ni con Firebase.

| Objeto | De qué se ocupa | Necesita red |
|---|---|---|
| `RingController` (`:ring`) | Alarmas propias, lo que suena ahora, y **todo lo que restringe** a los amigos | No, nunca |
| `Account` (`:sync:protocol`), dentro de `Sync` (`:sync`) | Cuenta, vínculos, permisos que amplían, alarmas para otros | Sí |

La regla para saber cuál usar: **restringir es inmediato y va por `RingController`; pedir o ampliar va por `Account`.**

## Módulos

```
core            Motor. Sin Android. Decide si algo suena, siempre con lo que hay en disco.
ring            Hace sonar: servicio, pantalla de alarma, avisos, base de datos, diagnóstico.
sync/protocol   Habla con el servidor según contract/. Sin Android: se prueba contra el servidor real.
sync            Lo une con el teléfono: Keystore, Firebase, trabajos con red.
lab             El laboratorio. No usa sync.
```

`sync` nunca decide si algo suena: entrega lo que llega a `Remote`, que implementa el motor.

## Arrancar

La `Application` implementa `RingHost` y arranca `Sync` en `onCreate`. Tiene que ser ahí: el sistema también abre el proceso solo para un aviso, incluso antes del primer desbloqueo.

```kotlin
class App : Application(), RingHost {
    private lateinit var sync: Sync

    override fun onCreate() {
        super.onCreate()
        sync = Sync.start(this, SyncConfig(BuildConfig.SERVER, push = receiver())) { news -> notify(news) }
    }

    override fun callerName(sender: String?) = sender?.let(sync::nameOf)
    override fun about(alarmId: String) = sync.textOf(alarmId)
    override fun aloud(alarmId: String) = sync.aloud(alarmId)
    override fun toTell() = sync.toTell()
    override fun alarmScreen() = AlarmActivity::class.java
    override fun openApp(): PendingIntent = …
}
```

- `receiver()`: `Fcm(this, projectId, appId, apiKey, senderId)` con los datos del proyecto de Firebase, o `null` si no hay. En la versión debug, `FakePush("http://10.0.2.2:8798")`, que solo existe en `src/debug`: créalo desde el `src/debug` de la app.
- Con `push = null` todo funciona, pero las alarmas solo llegan al abrir la app o cada 6 horas. Dilo en pantalla.
- `SyncConfig.doubtMs` (8 s): lo que se espera al servidor antes de rechazar una alarma sin permiso (D60). El registro `RingAwakeSync` escribe cuánto tardó, sin datos personales.
- En la primera actividad: `ring.boots.opened()` y `ring.tick(Wake.APP)` dentro de `ring.post { }` al abrir, para reponer lo que el sistema borró; `sync.opened()`, que además vuelve a pedir la dirección de Google si falta (`sync.address()` nulo: dilo), y `sync.watch()` mientras está en pantalla (`repeatOnLifecycle(STARTED)`), para ver los cambios al momento. Vuelve a conectar en cuanto hay red.
- `alarmScreen()`: la pantalla de alarma. Sin ponerla, sale la de `ring`. La tuya va en el manifiesto con `directBootAware`, `showWhenLocked`, `turnScreenOn`, `launchMode="singleInstance"` y `taskAffinity=""`, como `RingActivity`; el alias ya no hace falta. Antes del primer desbloqueo no puede leer nada privado: ni `Account`, ni preferencias normales.
- `aloud()`: lo que se lee en voz alta sobre el tono en cada ronda (D10). `sync.aloud` da la frase solo si esa persona tiene `speakText`, que viene apagado. Usa la voz del celular y nunca una que necesite internet; si no hay, suena como siempre.
- Pon `android:allowBackup="false"`: ni la sesión ni la dirección de avisos valen en otro celular. Las dos se guardan ya fuera de las copias, pero los nombres de las alarmas propias no. Añade `dataExtractionRules` con todo excluido: en algunas marcas `allowBackup` no impide la copia directa a otro celular.

## Alarmas propias (sin cuenta, sin red)

Las llamadas guardan en disco: usa `ring.post { }` o un hilo que no sea el principal. Vuelve a leer cuando cambie `ring.changes`.

| Qué | Cómo |
|---|---|
| Lista | `ring.owns()`; el nombre, con `ring.nameOf(id)` |
| Crear o cambiar | `ring.save(OwnAlarm(id, "07:00", setOf(1, 2, 3, 4, 5)), "Trabajo")` |
| Para un día concreto | `OwnAlarm(id, "07:00", date = "2027-01-04")`. Con `weekdays`, `date` es el primer día que cuenta |
| Encender o apagar | `ring.save(own.copy(enabled = false))` |
| Borrar | `ring.delete(id)` |
| Saltar solo la próxima / deshacer | `ring.skipNext(id)` / `ring.unskip(id)` |
| Siesta | `ring.nap(20 * MINUTE)` |
| Tono, volumen gradual, vibración | `Style(tone, volume, rampMs, vibrate)`; tonos en `Tone.entries`, o la dirección de uno del celular |
| Oír un tono | `ToneSample(context, lifecycle).play(style)`; `playing` dice si suena |
| Posponer | `Insistence.snoozeMs`; 0 quita el botón |
| Qué suena después | `ring.next()` |
| Historial (30 días) | `ring.rows()` con `phase == CLOSED`. Cada día de una repetida es una fila: `id@instante` |

- `weekdays`: 1 = lunes, 7 = domingo. Vacío: una sola vez, y luego se apaga sola.
- `save` devuelve `false` si ese día y hora ya pasaron: queda guardada y apagada. Dilo y pide otra fecha. Después de sonar conserva su `date`, así que para encenderla otra vez hay que cambiarla.
- Una excepción al guardar es que no hay espacio: no digas que quedó guardada. Si ya estaba guardada, sonará igual con el disco lleno.
- `skipNext` salta un día a la vez: hasta que pase, otra llamada no hace nada.
- `ring.put` y `ring.nap` devuelven `NOT_SCHEDULED` si falta el permiso de alarmas exactas (solo se puede quitar en Android 12): queda puesta de forma inexacta y puede sonar tarde, así que no prometas la hora (D69). `ring` muestra una notificación que lleva al ajuste y la quita al recuperarlo.
- `ToneSample` va en el hilo principal. Se calla sola al salir de la pantalla, a los 12 segundos, con una llamada o si empieza una alarma. `play` devuelve `false` si no se puede oír. Usa el volumen de alarma que tenga el celular en ese momento.
- El `id` lo pone la interfaz; que sea único (`UUID`) y sin `@`.
- Un tono del celular puede faltar, tardar o estar cerrado antes del primer desbloqueo: si en 1,5 segundos no está listo, suena el de siempre. `Tone.works(context, tono)` dice si se puede leer; espera a la respuesta, así que va fuera del hilo principal.
- El nombre no se ve antes del primer desbloqueo; la alarma suena igual.

## Lo que suena

`ring.scene` dice en cada momento qué pasa: `RINGING`, `PAUSED` (entre rondas), `CHECKING` («¿Sigues despierto?»), `WAITING`, `SNOOZED`, `HELD` (hay una llamada: vibra con su pantalla y su «Apagar», y suena en `scene.until` o en cuanto la llamada termine, D68) o `IDLE`. Botones: `stop()`, `awake()`, `snooze()` si `scene.canSnooze`, `silenceRound()`, `muteUntilTomorrow(sender)`. Callan el sonido antes de guardar nada. La pantalla de alarma ya existe en `ring`; la tuya tiene que llamar a `ring.seen()` en su `onStart`, porque desde una alarma inexacta el sistema puede no dejar arrancar el servicio hasta que hay algo en pantalla. En `HELD` deja las teclas de volumen a la llamada. Tocar el aviso que suena abre esa pantalla, no la app.

## Restringir a un amigo

`ring.pause(persona, hasta)`, `pauseAll(hasta)`, `cutAll()`, `revoke`, `block`, `unlink`, `decline(alarma)`, `skipNext(alarma)`, `muteUntilTomorrow`. Sin `hasta`, dura hasta que se quite.

**Reducir sin red:** `ring.limit(persona, límites)` acorta el horario, quita «despertar ahora» o pasa a «aceptar cada una». Los límites salen de los ajustes nuevos:

```kotlin
val limits = new.limitsFrom(friend.iAllow!!)
if (limits != null) ring.post { ring.limit(person, limits) } else account.allow(person, new)
```

`limitsFrom` da `null` si algo se amplía o si cambia otra cosa (avisos al día, textos, duración): eso va por `account.allow`, con red. Aunque se le pida más, `limit` nunca amplía. Lo que ya estaba puesto una sola vez y no cabe se descarta aquí, igual que en el servidor; una repetida pierde solo los días que no caben; lo que está sonando sigue. Lo aceptado una por una se respeta.

Si se amplía o se quita una pausa mientras una restricción espera, primero se envía esa restricción; sin red, la acción responde `Offline` y no cambia nada.

Mandan aquí desde ese instante, también sin red. `state.restrictionsWaiting` es `true` mientras el servidor no lo sepa: di «Aplicado en este celular; se enviará al tener conexión», no que falló.

`ring.setFriendRings(style, insistence)`: cómo suenan e insisten aquí las alarmas de amigos.

## `account.state`

`StateFlow<State>`. Todo lo que se muestra de los amigos sale de aquí.

- `stage`: `LOCKED` (encendido y sin desbloquear), `NONE`, `OPEN`, `CLOSED_ELSEWHERE` (la cerraron desde otro sitio: dilo una vez y llama a `understood()`), `UNREADABLE` (lo guardado de la cuenta no se puede leer: ya se quitaron de aquí las alarmas y los permisos de amigos; dilo y llama a `understood()`).
- `friends`: `iAllow` es lo que **este celular aplica ahora**, no lo que cree el servidor. `suspended`: esa persona entró en otro celular; pregunta si es ella y llama a `trust`.
- `linking`: con `CONFIRM_HERE` muestra `matchOptions` y pide el número que dice la otra persona; con `WAITING_OTHER`, muestra `match`; `UNKNOWN` es de un servidor más nuevo: pide actualizar. Un `mode` desconocido se lee como `ASK` (D71) y un `lasts` desconocido, como 24 horas.
- `incoming`: lo que pusieron para mí. `asks`: no suena hasta aceptarla.
- `outgoing`: lo que puse para otros, con `state`. `state.cancellable` dice si mostrar «Cancelar». `text` es lo que escribí, guardado en este celular hasta que la alarma sale de la lista; `hasText` con `text` nulo: se escribió en otro aparato.
- `ringsHere`: `false` si suena otro celular de esta cuenta.
- `approvalsFrom`: la clave es nueva y no se puede ampliar nada hasta entonces.
- `syncedAt`: cuándo respondió el servidor por última vez. Si es viejo, dilo.

`account.connection` va aparte: `UNKNOWN`, `ONLINE` u `OFFLINE`, según si el servidor respondió la última vez. Con `sync.watch()` cambia solo.

`UNKNOWN` en una alarma es un estado de un servidor más nuevo: muéstralo como «Actualiza la app», nunca como si hubiera ido bien.

## Acciones de `Account`

Todas son `suspend`, se pueden llamar desde el hilo principal y devuelven `Answer`:

| Respuesta | Qué decir |
|---|---|
| `Done(valor)` | Hecho |
| `Refused(code, retryAfterSeconds)` | El servidor dijo que no; `code` está en `contract/README.md` |
| `Offline(maybeSent = false)` | Sin conexión. No se envió |
| `Offline(maybeSent = true)` | No se sabe si llegó. Ofrece repetir **el mismo** `Draft` |
| `NotApproved` | No puso la huella ni el PIN |
| `NeedsScreenLock` | El celular no tiene bloqueo de pantalla: pide que lo active |
| `KeyNotReady(desde)` | «Podrás dar permisos mañana a las 10:40» |
| `SignedOut` | No hay cuenta aquí |

Sin espacio en el celular la respuesta es `Refused("no_space")`, que no viene del servidor. `understood()` también devuelve `Answer`. `Refused("key_unavailable")` tampoco viene del servidor: el Keystore falló, no cambió nada y se puede repetir.

- **Cuenta:** `create(nombre)`, `rename`, `delete`, `signOut` (necesita red), `devices`, `closeDevice`.
- **Entrar en este celular:** `startLogin()` da `code` (muéstralo como QR) y `waitLogin(login)` espera hasta que el otro lo apruebe. **Aprobar a otro:** `inspectLogin(code)`, muestra quién es, y `approveLogin(code)`.
- **Vincular:** `invite()` da `qr`, `code` y `link`; el texto del QR y del enlace es `Links.invitation(web, secreto)`. Lo que se lee o se pega pasa por `Links.read(texto)`: `FRIEND` va a `openInvite` (solo mira) y luego a `acceptInvite`; `LOGIN` va a `inspectLogin`. Después, `confirm(persona, número, permiso)`.
- **Permitir:** `allow(persona, Settings)`, `renew`, `resume`, `resumeAll`, `unblock`, `trust`, `accept(alarma)`, `unskip(alarma)`, `setNowTotalPerDay`, `setRepeatChanges`. Piden huella o PIN solo si amplían.
- **Despertar:** `send(Draft.now(personas, texto))` o `send(Draft.at(personas, "2026-12-30", "07:00", texto, días))`. Devuelve un `Created` por persona. `card(persona)` dice si está listo y cuántos avisos quedan hoy. `edit`, `cancel`.

«Despertar ahora» no se guarda nunca para después: si no se envió, dilo.

## Avisos con la app cerrada

`News` llega al bloque de `Sync.start`, desde otro hilo: `Status` (qué pasó con una alarma que puse), `Proposal`, `Confirm`, `Warning`, `SignedOut` y `AccountUnreadable`. La app decide el canal y el texto. No escribas nombres ni textos en los registros.

## ¿Puede sonar?

`Diagnosis.run(context)` da la lista de comprobaciones y `SettingsScreens.open` lleva a cada ajuste. `DeviceGuide.of(Build.MANUFACTURER, nombre)` tiene los pasos de Samsung, Xiaomi, Motorola, Honor, Huawei, Oppo, Realme, OnePlus, Vivo, Tecno, Infinix, Pixel y una general.

En algunos celulares con Android 9 y cifrado antiguo aparece «PIN al encender»: tras un reinicio, el sistema no arranca hasta poner el PIN y ninguna app puede sonar.

## Dónde se guarda

| Qué | Dónde | Antes del primer desbloqueo |
|---|---|---|
| Alarmas, permisos, eventos y órdenes en cola | `ring.db`, almacenamiento cifrado por dispositivo | Se lee: por eso suena tras reiniciar |
| Sesión, nombres de amigos y textos | `no_backup/account`, cifrado con el desbloqueo | No se lee: suena como «Alarma de un amigo» |
| Nombres de las alarmas propias | Preferencias `names`, cifrado con el desbloqueo | No se lee: «Alarma» |
| Clave para aprobar | Keystore | No sale del celular |
| Lo que se apagó con el disco lleno | `aside`, 4 KB reservados de antemano, junto a `ring.db` | Se lee: no vuelve a sonar aunque el proceso muera |

La base tiene versión 2. Un cambio es una lista nueva en `RingSchema`, nunca editar las que ya existen.

## Probar

```
cd android
./gradlew :core:test :ring:testDebugUnitTest :sync:protocol:test :sync:testDebugUnitTest :lab:testDebugUnitTest
```

`:sync:protocol:test` arranca el servidor real de `server/` en Node (`src/test/node/world.ts`), con un reloj que se mueve a mano, y lo cierra al terminar. Necesita `npm install` en la raíz.

Con el emulador y el servidor de desarrollo (`npm run dev`): servidor `http://10.0.2.2:8797` y avisos `http://10.0.2.2:8798`.
- **En Android 17 instala con `adb install -g`.** Hablar con 10.0.2.2 pide el permiso de red local (`ACCESS_LOCAL_NETWORK`); sin él, todo parece sin conexión. Solo está en la versión debug.
- El FCM simulado no da el permiso de arrancar desde segundo plano que da un aviso urgente real: con la app en segundo plano puede tardar unos 5 a 10 segundos en sonar.

El recorrido que ya se hizo se repite con `android/lab/scripts/sync.sh` (versión `trial` del laboratorio, con cuenta) y `android/lab/scripts/friend.ts` (servidor, FCM simulado y un amigo que se maneja con `curl`).
