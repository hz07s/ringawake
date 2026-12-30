# Permisos, privacidad y seguridad

Fecha de consulta: 2026-12-29. No cubre competencia ni elección de tecnología.

**Cómo leer las marcas**

| Marca | Significado |
|---|---|
| [O] | Comprobado en fuente oficial o en el texto original de la norma, con enlace |
| [A] | Artículo académico leído en el original |
| [T] | Fuente de terceros, o página oficial que solo pude leer en el extracto del buscador (se indica) |
| [NC] | No confirmado |
| [P] | Propuesta de diseño. Ninguna fuente fija ese valor: es criterio propio y debe ajustarse al probar |

La sección 7 no es asesoría legal. Quién es quién: **quien recibe** es el dueño del celular que suena; **quien despierta** es la persona autorizada.

---

## Lo que cambia decisiones

1. **La regla central: reducir se puede desde cualquier lado, ampliar solo desde el celular que suena y desbloqueado.** Pausar, bloquear y revocar no piden clave ni internet. Vincular, dar más permiso o ampliar el horario pide huella o PIN. Esto resuelve a la vez el celular prestado, la cuenta robada y la web de control. [P]
2. **El permiso se comprueba dos veces: en el servidor y en el celular justo antes de sonar.** Si solo decide el servidor, revocar sin internet no funciona. Hay un caso publicado de un timbre Ring en el que la ex pareja siguió entrando después de dos cambios de contraseña ([Stephenson et al., USENIX Security 2023](https://www.usenix.org/system/files/usenixsecurity23-stephenson-vectors.pdf)). [A]
3. **Se muestra el estado de la alarma, nunca el de la persona.** Nada de «en línea», última conexión, batería ni historial. Google Play solo admite apps para vigilar a otra persona si son de padres a hijos o de empresa a empleado, y excluye a la pareja «even with their knowledge and permission» ([política de Stalkerware](https://support.google.com/googleplay/android-developer/answer/9888380?hl=en)). Un historial de a qué hora se despierta un amigo acerca la app a eso. [O] la norma, [P] la lectura.
4. **Las alarmas repetidas no dicen a qué hora se apagaron.** Una alarma diaria con «la apagó» sería un registro diario del sueño. [P]
5. **Revocar, pausar y bloquear se ven igual desde fuera: «No disponible ahora».** No se envía ningún aviso al momento. En las entrevistas a víctimas, que el agresor note el cambio es una barrera para protegerse ([Stephenson et al., barrera B8](https://www.usenix.org/system/files/usenixsecurity23-stephenson-lessons.pdf)). [A]
6. **«Despertar ahora» funciona desde el primer minuto, de 05:00 a 22:00 y hasta 3 veces al día.** Fuera de ese horario no suena y quien despierta lo sabe al instante. Así el caso de la exposición funciona sin configurar nada y el acoso de madrugada queda cerrado de fábrica. [P]
7. **La voz queda fuera de la primera versión.** Es lo que más daño hace (suena en alto ante terceros) y lo que más obliga: moderación, almacenamiento y borrado. Un texto corto cubre el caso. [P]
8. **Sin cifrado de extremo a extremo en la primera versión, pero sin mandar el texto por FCM.** El aviso lleva solo identificadores; el texto se pide al servidor propio. Firebase propone justo esa alternativa ([documentación de cifrado](https://firebase.google.com/docs/cloud-messaging/encryption)). [O]
9. **El QR para vincular a un amigo y el QR para abrir la web deben ser incompatibles.** En Signal se disfrazaron códigos de «vincular dispositivo» como invitaciones a grupos ([Google Threat Intelligence, feb. 2025](https://cloud.google.com/blog/topics/threat-intelligence/russia-targeting-signal-messenger)). [O]
10. **Entre amigos hace falta poca formalidad; para publicar, bastante.** Lo segundo incluye política de privacidad, borrado de cuenta desde la web, reporte de usuarios, inscripción del banco de datos y revisión legal (sección 7).
11. **Límite honesto:** la app no puede impedir que alguien obligue a otra persona, en persona, a aceptar un vínculo. Puede hacer que no quede oculto, que caduque y que se corte sin dejar señal.

---

## 1. Modelo de permisos por persona

### 1.1 Principios

- El permiso es **por persona y en un solo sentido**. Que Ana pueda despertar a Beto no implica lo contrario. Al vincularse se ofrecen los dos sentidos, pero cada uno acepta el suyo en su celular.
- Nunca se hereda: estar en el mismo grupo no autoriza a nadie.
- El horario se mide con la hora local de **quien recibe**.
- Ante la duda, no suena, y quien despierta lo sabe enseguida.

### 1.2 Qué se autoriza y con qué valor inicial [P]

| Permiso | Inicial | Regla |
|---|---|---|
| **Despertar ahora** | Sí | De 05:00 a 22:00. Hasta 3 al día por persona |
| **Insistir** | Sí, incluido en lo anterior | Hasta 3 rondas de 2 min con 3 min de pausa: 12 min en total. Termina al apagar |
| **Alarma a una hora** | Sí | Dentro del horario queda puesta y avisa a quien recibe, con botón «Quitar». Fuera del horario queda como solicitud hasta que la acepte. Hasta 3 al día por persona, separadas 10 min |
| **Mensaje de texto** | Sí | 140 caracteres, sin enlaces activos ni imágenes. Oculto con la pantalla bloqueada |
| **Repetir** (días de la semana) | Pide permiso cada vez | Quien recibe acepta esa alarma concreta. Caduca a los 30 días |
| **Voz** | No existe en la primera versión | Después: apagada de fábrica y se oye solo al tocar «Escuchar», una vez apagada la alarma |
| **Ver estado** | Fijo, sin interruptor | Lo mínimo de la sección 4. No se vende como permiso: no hay un nivel «ver más» |

### 1.3 Límites y pausas [P]

| Límite | Valor inicial | Por qué |
|---|---|---|
| Entre dos «Despertar ahora» de la misma persona | 5 min desde que termina el anterior | Permite insistir si se volvió a dormir y evita el bombardeo |
| Después de «Ya estoy despierto» | 30 min sin «Despertar ahora» de nadie | Quien recibe lo dijo expresamente |
| Suma de todas las personas | 6 «Despertar ahora» al día por celular | Frena a un grupo coordinado |
| Alarmas futuras pendientes | 5 por persona | Evita llenar el celular |
| Personas vinculadas | 20 | Es una app de confianza, no una red social |
| Caducidad del permiso | 90 días, renovable con un toque | Los accesos compartidos suelen seguir abiertos porque nadie recuerda cerrarlos ([A], *Abuse Vectors*, sección de revocación). Se avisa a **quien recibe** 7 días antes |

El límite de cada persona es visible para ella («te quedan 2 hoy»). El límite global se muestra como «No disponible ahora» para no revelar que otros también lo están llamando.

**Pausas**, siempre a mano y sin explicación: una persona o todos, durante 1 hora, hasta mañana o hasta que yo la quite. «Hasta que yo la quite» recuerda cada 7 días que sigue activa, solo a quien recibe.

### 1.4 Qué preguntar al vincularse

Una sola tarjeta, con todo relleno y un botón **Permitir**:

> **Ana podrá hacer sonar este celular**, aunque esté en silencio.
> 1. Qué puede hacer: **Despertarme ahora y ponerme alarmas** / Solo proponer alarmas que yo acepte
> 2. Horario: **05:00 a 22:00** / Solo mañanas (05:00 a 12:00) / Elegir
> 3. Hasta cuándo: **90 días** / Solo 24 horas / 7 días

Después se ofrece «Probar cómo suena», que quien recibe pulsa y que además comprueba los permisos de Android. Lo demás (volumen, límites, texto en pantalla bloqueada) va en ajustes, no en este paso.

«Solo 24 horas» cubre el caso «despiértame mañana para la exposición» sin dejar una puerta abierta.

### 1.5 El caso principal, paso a paso

1. 06:40. Beto no responde. Ana abre la app, toca a Beto y mantiene pulsado «Despertar ahora» un segundo (evita toques accidentales).
2. El servidor comprueba vínculo, horario, pausa y límites. El celular de Beto repite la comprobación y suena.
3. Ana ve «Sonando». Si Beto apaga, ve «La apagó». Si toca «Ya estoy despierto», ve eso.
4. Si la apagó y no contesta, Ana puede repetir a los 5 min, hasta 3 veces.
5. Si nada llega, Ana ve «No ha llegado. Llámale» antes de un minuto.

---

## 2. Vinculación segura

### 2.1 Flujo

1. Ana elige «Vincular a un amigo». La app crea una invitación y muestra **QR**, **código** y **enlace**.
2. Beto la abre. Ve el nombre que puso Ana y el aviso «Puede ser cualquiera: confirma con tu amigo».
3. Beto elige lo que permite y confirma con huella o PIN.
4. Los dos ven el mismo **número de 2 cifras**. En persona se ve al instante; a distancia se dice por llamada.
5. Ana elige ese número entre tres opciones y decide qué permite ella. **Nada está activo hasta este paso.**
6. Cada uno pone su propio nombre al otro. Ese nombre local es el que aparece al sonar, así que cambiarse el nombre no sirve para hacerse pasar por otro.
7. A las 24 h y a los 7 días, cada celular recuerda: «Ana puede hacer sonar este celular. ¿Sigue bien?», con «Quitar» a la vista.

### 2.2 Valores [P], con su referencia

| Medio | Secreto | Dura | Notas |
|---|---|---|---|
| QR | 128 bits al azar | 10 min | Se renueva al volver a mostrarlo |
| Código escrito | 8 caracteres sin letras confusas (alfabeto de 32: unos 1,1 billones de combinaciones, 40 bits) | 10 min | Formato `XXXX-XXXX` |
| Enlace | 128 bits al azar | 24 h | Abre la app y muestra la invitación; **nunca** acepta por sí solo |

- Un solo uso, cancelable, y 5 invitaciones pendientes por cuenta como máximo.
- 5 códigos fallidos en 15 min por cuenta y también por IP: bloqueo de 15 min. El mismo mensaje para código inexistente, usado o vencido.
- El servidor guarda el **hash** del secreto, no el secreto.
- Referencia: NIST SP 800-63B-4 pide al menos 6 cifras en estos secretos, 10 minutos de validez, un solo uso y límite de intentos, con 100 fallos seguidos como techo ([NIST](https://pages.nist.gov/800-63-4/sp800-63b.html)). La norma trata de iniciar sesión, no de vincular amigos: se usa como guía. [O]
- Cálculo: con 1000 invitaciones vivas y 10 000 intentos que lograran pasar los límites, la probabilidad de acertar alguna es cerca de 1 en 100 000. Aun así faltaría la confirmación del paso 5.

### 2.3 Vincular la web

- Es **otra pantalla**, «Abrir mi cuenta en un navegador», con otro formato de código. El lector de amigos rechaza un código de web y al revés, con una explicación.
- El celular muestra navegador y sistema, y avisa: «Esto abre TU cuenta. Si alguien te mandó este código, cancela». Pide huella o PIN.
- Motivo: además del caso de Signal, en diciembre de 2025 se describió una campaña que secuestra cuentas de WhatsApp haciendo que la víctima apruebe un emparejamiento ([Malwarebytes](https://www.malwarebytes.com/fr/blog/news/2025/12/the-ghosts-of-whatsapp-how-ghostpairing-hijacks-accounts)). [T]

---

## 3. Casos de abuso y su defensa

### 3.1 Lo que enseñan los casos publicados

- **Despertar a alguien a distancia ya se ha usado para acosar.** Un hombre accedía al timbre Ring de su ex pareja para espiarlo y hacerlo sonar de madrugada ([*Abuse Vectors*, USENIX 2023](https://www.usenix.org/system/files/usenixsecurity23-stephenson-vectors.pdf)). En otro caso, luces inteligentes que parpadeaban impedían dormir a la víctima ([*Lessons*, USENIX 2023](https://www.usenix.org/system/files/usenixsecurity23-stephenson-lessons.pdf)). [A]
- **El abuso puede venir del uso previsto, sin hackear nada.** El primer estudio lo llama *Intended Use* y pide avisos claros, registros fáciles de ver y permisos fáciles de revocar. [A]
- **Falta la prueba.** «¿Sabe que fue él? ¿Tiene pruebas?». Además, quien abusa puede borrar el registro si lo comparte. Por eso el registro es de quien recibe y nadie más lo borra. [A]
- **La vigilancia se confunde con cariño.** Una encuesta australiana a más de 2000 personas halló que el 18,6 % de quienes tienen entre 18 y 24 años considera razonable poder rastrear a la pareja cuando quiera ([eSafety](https://esafety.gov.au/newsroom/media-releases/youth-support-for-tracking-apps-raises-red-flag-for-coercive-control)). [T] La página bloqueó la lectura; la cifra sale del extracto del buscador.
- **La privacidad debe venir puesta.** «Users should not have to be knowledgeable about app settings in order to have privacy» ([NNEDV Safety Net](https://www.techsafety.org/considerations-app-developers)). [O] como guía de esa organización.
- **Un botón para cortar todo.** Apple ofrece en Comprobación de seguridad dejar de compartir con todas las personas y apps a la vez, y advierte que conviene pensar antes en el efecto sobre la propia seguridad ([Apple](https://support.apple.com/guide/personal-safety/ips2aad835e1/web)). [O]

### 3.2 Casos

| Caso | Defensa | Lo que queda sin resolver |
|---|---|---|
| **Ex pareja** | Caducidad a 90 días, recordatorios, revocar sin aviso ni señal distinta, bloquear impide volver a invitar | Puede sospechar por el «No disponible» |
| **Acoso de madrugada** | De 22:00 a 05:00 no suena salvo alarmas aceptadas una a una; límites por persona y por celular | Si quien recibe amplió el horario; le queda el límite de 3 |
| **Celular prestado o tomado un momento** | Vincular y ampliar pide huella o PIN; recordatorios a las 24 h y 7 días; lista de quién puede hacerlo sonar en la pantalla principal | Celular sin bloqueo de pantalla: se advierte y se recuerda también a la hora |
| **Vinculado a la fuerza** | Pausa y revocación discretas; «Solo 24 horas»; salida rápida; no existe modo imposible de quitar | La presión en persona. La app no lo soluciona y no debe prometerlo |
| **Padres o jefes que presionan** | Sin modo supervisor, sin informe de cumplimiento, sin historial para quien despierta, sin exportar. «No disponible ahora» no delata una pausa | Presión fuera de la app |
| **Broma en clase o misa** | Pausa rápida (1 h), 3 al día, mantener pulsado, aviso «sonará fuerte aunque esté en silencio», y al apagar, «Silenciar a Ana hasta mañana» | El primer timbrazo. Quien tenga clases puede elegir «Solo mañanas» o pausar |
| **Texto ofensivo** | 140 caracteres, sin enlaces, oculto con pantalla bloqueada; botón para no recibir texto de esa persona; bloquear y reportar | El primer mensaje |
| **Audio ofensivo** | No hay voz en la primera versión | – |
| **Cuenta de un amigo robada** | Entrar en un celular nuevo suspende sus permisos hasta que cada persona vuelva a aceptarlo; lista de sesiones; límites | Celular robado y desbloqueado: hasta 3 timbrazos por contacto dentro del horario |
| **Usar el estado para saber cuándo duerme** | No hay consulta silenciosa: solo se sabe algo haciendo sonar el celular, con límite de 3; sin horas exactas; repetidas sin detalle; borrado del estado | Cada timbrazo real sí revela si respondió. Es inherente al caso de uso |
| **Quien cree la app espía a sus amigos** | Se guarda poco y se borra pronto; se dice con claridad que el servidor puede leer los textos | Confianza en quien opera el servidor (sección 6.4) |

No usaría «si acaba de usar el celular, no suenes» para frenar bromas. Quien apaga su propia alarma medio dormido y vuelve a dormirse es justo el caso principal.

---

## 4. Qué ve quien pone la alarma

**Regla:** se responde «¿va a sonar?, ¿sonó?, ¿la apagó?» sobre *esa* alarma. No se responde nada sobre la persona.

### 4.1 Lista cerrada de estados [P]

| Lo que ve | Cuándo | Qué significa |
|---|---|---|
| **Enviando** | Hasta que hay respuesta | Aún no confirma el celular |
| **Lista en su celular** | Alarma a una hora | El celular la guardó y puede sonar |
| **Esperando que la acepte** | Fuera de horario o repetida | No sonará si no acepta |
| **Sonando** | En directo | Confirmado por el celular, no supuesto por el servidor |
| **La apagó** | En directo | Alguien tocó «Apagar» |
| **Dice que está despierto** | En directo | Tocó ese botón |
| **Sonó y nadie la apagó** | Al terminar las rondas | Conviene llamar |
| **No ha llegado. Llámale** | Al minuto en «Despertar ahora» | Sin motivo técnico. Aún puede sonar hasta los 10 min, y se puede cancelar |
| **No llegó** | A los 10 min | Se anuló: ya no sonará tarde |
| **Fuera del horario que eligió** | Al intentarlo | El horario ya aparece en la ficha |
| **No disponible ahora** | Al intentarlo | Texto único para pausa, bloqueo, revocación, caducidad, límite global o celular sin permisos |

Debajo del último siempre aparece la misma ayuda: «Puede haberlo pausado, haber vencido el permiso o tener el celular sin configurar. Llámale». Es verdad en todos los casos y no señala ninguno.

En la ficha del amigo solo hay su nombre, el horario permitido, los intentos que quedan y **Listo** o **Sin confirmar**. «Listo» significa que el celular dio señal en las últimas 24 h. No se muestra la hora ni un dato más fino, porque equivaldría a «última conexión».

### 4.2 Por cuánto tiempo

- El resultado se ve hasta **2 horas** después de terminar. Luego desaparece de la app y de la web, y el servidor lo borra antes de 24 h de cara a quien despierta.
- Una alarma futura que ya no va a sonar cambia a «No disponible ahora» en la lista y **avisa 2 horas antes de la hora prevista**, o al momento si falta menos. Así no hay fallo silencioso y tampoco una notificación en el instante de revocar.
- **Repetidas:** solo «Programada» o «No disponible ahora».
- **Grupos:** quien creó la alarma ve el resultado de cada persona. Los demás no ven nada del resto.

### 4.3 Lo que nunca se muestra

En línea, última conexión, batería, red, ubicación, modelo, modo No molestar, volumen, otras alarmas, otras personas vinculadas, hora exacta en que apagó, veces que pospuso, si leyó el texto, rachas, estadísticas ni historial. Tampoco si está en llamada o conduciendo.

La base es conocida: en 2017 se demostró que con solo registrar el «en línea» de WhatsApp se deducen las horas de sueño ([Rob Heaton](https://robertheaton.com/2017/10/09/tracking-friends-and-strangers-using-whatsapp/)). [T] WhatsApp añadió después la opción de ocultarlo ([gHacks, 2022](https://www.ghacks.net/2022/11/07/how-to-hide-your-whatsapp-online-status/)). [T]

### 4.4 Lo que ve quien recibe

Todo: quién, cuándo, tipo, texto y resultado, durante 30 días y guardado en su celular. Quien despierta no puede editarlo ni borrarlo, y se conserva aunque se revoque el vínculo. Sirve como prueba.

---

## 5. Apagado seguro

### 5.1 Garantías

- **Apagar nunca espera a la red.** Primero se corta el sonido y después se intenta informar.
- **Pantalla de alarma, sin desbloquear:** «Apagar» grande, «Ya estoy despierto» y, más pequeño, «Silenciar a Ana hasta mañana» y «Bloquear a Ana».
- El botón de volumen silencia la ronda en curso. El de encendido también, si Android permite detectarlo [NC]: hay que probarlo.
- Sin retos obligatorios (cuentas, fotos, agitar). Quien despierta no puede exigirlos nunca.
- **Tope propio en el celular:** aunque se cierre la app o falle el servidor, el sonido se corta al terminar la ronda.
- La lista local de bloqueos y pausas se aplica sin internet y se sincroniza después. Si servidor y celular discrepan, gana lo más restrictivo.
- **«Cortar todo»** en ajustes: pausa a todos, cancela alarmas de otros y cierra las sesiones web. Restaurar pide huella o PIN.
- Si todo falla, desinstalar o forzar el cierre también lo para. La app no debe pedir permisos de administrador del dispositivo.

Datos de Android que afectan a esto [O]:

- Una acción de notificación con `setAuthenticationRequired(false)` deja que **el sistema decida** si pide desbloquear ([referencia](https://developer.android.com/reference/android/app/Notification.Action.Builder)). Por eso el botón principal debe estar en la pantalla de alarma, no solo en la notificación, y hay que probarlo en el Redmi 12.
- Con el celular en uso, el aviso de pantalla completa aparece como notificación emergente ([guía](https://developer.android.com/develop/ui/views/notifications/time-sensitive)). Es deseable: no tapa el mapa ni una llamada.
- Las alarmas registradas se borran al reiniciar ([AlarmManager](https://developer.android.com/reference/android/app/AlarmManager)), y antes del primer desbloqueo solo está disponible el almacenamiento cifrado de dispositivo. Android pide no mover ahí tokens ni contraseñas ([Direct Boot](https://developer.android.com/training/articles/direct-boot)). Ahí va lo mínimo: hora, identificador y nombre local. Ni textos ni credenciales.

### 5.2 Manejando o en una emergencia [P]

| Situación | Comportamiento |
|---|---|
| **En llamada**, incluida una de emergencia | No suena encima: solo notificación. Suena al colgar si no pasaron 10 min. Quien despierta ve «Enviando» y luego lo que corresponda |
| **Conectado a Android Auto** | No suena; queda la notificación. Android ofrece [`CarConnection`](https://developer.android.com/reference/androidx/car/app/connection/CarConnection) para detectarlo [O]. Quien despierta ve «No disponible ahora» |
| **Manejando sin Android Auto** | No se detecta: pedir actividad o ubicación contradice el resto del diseño. Mitigan el arranque suave, el botón grande y el corte a los 2 min |

### 5.3 Volumen y duración [P]

- Sube de 20 % al máximo elegido en 30 s. Máximo inicial: 80 % del volumen de alarma. Lo decide **solo quien recibe**.
- Si el volumen de alarma está en cero, la app usa el elegido y después restaura el anterior. Se explica al vincular.
- Ronda de 2 min, configurable entre 1 y 5. Tres rondas como máximo.
- Con audífonos: máximo 50 % y subida igual de gradual.
- No encontré una norma sobre volumen o duración de alarmas de celular. La recomendación OMS/UIT H.870 trata la escucha personal (80 dB durante 40 h a la semana en adultos) y no este uso ([UIT](https://www.itu.int/itu-t/recommendations/rec.aspx?lang=en&rec=13967)). [T], leída en extracto.

---

## 6. Amenazas técnicas

### 6.1 Amenazas y controles

| Amenaza | Control |
|---|---|
| **Pedir por identificador ajeno** (primer riesgo de API según OWASP) | Cada petición comprueba dueño y vínculo en el servidor, con identificadores al azar y pruebas que bloquean el cambio si fallan ([OWASP API1:2023](https://api-security.owasp.org/editions/2023/en/0xa1-broken-object-level-authorization)) [O] |
| **Confiar en la app o la web** | Horario, límites, pausa y caducidad se calculan en el servidor y se repiten en el celular. Lo que la web oculte también lo rechaza el servidor |
| **Robo de la credencial de envío de FCM** | Solo en los secretos del servidor, nunca en la app, la web ni git. Google advierte que con las antiguas claves de servidor expuestas se podía notificar a todos los usuarios ([Google](https://support.google.com/faqs/topic/11015404?hl=en)) [T], extracto. El celular ignora avisos de vínculos que no tiene |
| **Registro de FCM ajeno o viejo** | Se asocia a la sesión autenticada, se quita al cerrar sesión, al recibir `UNREGISTERED` y por antigüedad. En Android caduca a los 270 días sin actividad ([Firebase](https://firebase.google.com/docs/cloud-messaging/manage-tokens)) [O] |
| **Mensaje repetido o tardío** | Identificador único, hora de emisión y vencimiento. El celular recuerda los ya vistos. «Despertar ahora» vence a los 10 min y nunca suena después: deja una notificación «Ana quiso despertarte a las 06:40» |
| **Cancelación que no llega** | Quien cancela ve «Cancelación pendiente: aún puede sonar» hasta que el celular confirme |
| **Robo de la sesión web** | Cookie `HttpOnly`, `Secure`, `SameSite=Strict`; política de contenido estricta, sin `frame`, comprobación de origen. Nada en `localStorage`. Caduca a las 12 h sin uso y a los 7 días en total [P] |
| **Texto que inyecta código** | Texto plano siempre, en web y Android. Sin HTML ni enlaces activos |
| **Otra app tapa el botón «Permitir»** | `setHideOverlayWindows(true)` y filtrar toques tapados en las pantallas de permiso ([Android](https://developer.android.com/privacy-and-security/risks/tapjacking)) [O] |
| **Otra app o un enlace dispara una alarma** | Componentes no exportados, `PendingIntent` inmutables, enlaces verificados que solo abren la pantalla de confirmación |
| **Datos en los registros del servidor** | Sin textos, nombres, códigos ni tokens |

**Identidad.** No guardar contraseñas propias: usar un proveedor de identidad o claves de acceso; cuál, lo decide quien vea la tecnología. Entrar en un celular nuevo suspende los permisos **que esa cuenta tenía sobre otros** hasta que cada persona toque «Sí, es Ana». No bloquea que a ella la despierten, salvo que ese celular nuevo reemplace al anterior: ahí confirma ella con su huella o PIN.

**Aviso para quien elija la tecnología** [O]: Firebase está pasando de tokens a identificadores de instalación (FID), y la guía de Doze ya recomienda los mensajes `RemoteNotification` y `BackgroundSync` de una versión nueva ([Android](https://developer.android.com/training/monitoring-device-state/doze-standby)), que la propia Firebase describe como vista previa ([FCM v2](https://firebase.google.com/docs/cloud-messaging/send/v2-api)). `BackgroundSync` puede retrasarse. Consecuencia de seguridad: **una revocación o cancelación nunca debe depender de que llegue un mensaje silencioso**.

### 6.2 Límites de uso en el servidor [P]

| Acción | Límite |
|---|---|
| Despertar y alarmas | Los de 1.3, contados en el servidor en una operación atómica |
| Crear invitaciones | 10 por hora y cuenta |
| Probar códigos | 5 fallos en 15 min por cuenta y por IP |
| Invitar a quien te bloqueó | Falla con el mensaje genérico, sin límite de tiempo |
| Peticiones en general | 60 por min y cuenta |

### 6.3 Repetición y orden

El celular solo suena si se cumplen **todas**: vínculo activo en su copia local, sin pausa ni bloqueo, dentro del horario, sin vencer, identificador no visto y límite local no superado. El reloj del celular puede estar mal: si difiere del servidor más de 5 min, para «Despertar ahora» se usa la hora del servidor.

### 6.4 ¿Cifrado de extremo a extremo?

**Primera versión: no.** Motivos:

- El dato más delicado es *quién despierta a quién y cuándo*, y ese cifrado no lo oculta: el servidor lo necesita para aplicar límites.
- La web de control, el cambio de celular y la recuperación exigen gestionar claves. Un error ahí produce una alarma que no suena o sin texto.
- Con 140 caracteres y borrado en 24 h, el beneficio es pequeño.

A cambio: TLS, texto fuera de FCM, borrado temprano y una frase clara en la app: «Quien administra el servidor podría leer los mensajes. No escribas nada privado». Si el texto no se puede bajar, **la alarma suena igual**, con «Ana quiere despertarte».

**Si se añade voz:** ahí sí conviene cifrar cada audio con una clave propia y borrarlo al escucharse o a las 24 h. Reportar enviaría el audio solo si quien recibe lo decide.

### 6.5 Qué guardar y cuándo borrarlo [P]

| Dato | Dónde | Se borra |
|---|---|---|
| Cuenta: identificador del proveedor y nombre visible | Servidor | Al eliminar la cuenta |
| Permiso, horario, caducidad | Servidor y celular de quien recibe | Al revocar; el bloqueo se conserva hasta quitarlo |
| Nombre local del amigo | Solo en el celular | Al desvincular |
| Secreto de invitación (hash) | Servidor | Al usarse o vencer, máximo 24 h |
| Alarmas futuras | Servidor y celular | Al terminar, máximo 24 h |
| Texto | Servidor hasta entregarlo; celular | Servidor: al entregarse, máximo 24 h tras la alarma. Celular: 30 días |
| Resultado | Servidor | Oculto a las 2 h, borrado a las 24 h |
| Contadores y metadatos del evento, sin texto | Servidor | 30 días, para límites y reportes |
| Última señal del celular | Servidor, redondeada al día | Se sobrescribe |
| Registro de FCM | Servidor | Al salir, al fallar o a los 60 días sin señal |
| IP | Solo para límites de intentos | 24 h |

No se recogen contactos, teléfono, ubicación, identificador de publicidad ni analítica de terceros.

**Punto por resolver antes de publicar:** el artículo 46 del reglamento peruano pide conservar **al menos 2 años** ciertos registros de interacción con los datos (sección 7.2). Choca a primera vista con los 30 días. Una salida es guardar aparte un registro de accesos administrativos, sin texto ni resultado de alarmas; hay que validarla con un abogado.

---

## 7. Ley y tiendas

### 7.1 Qué hace falta y cuándo

| Tema | Entre amigos | Para publicarla |
|---|---|---|
| Explicar qué se guarda y pedir aceptación | Sí, en una pantalla | Política de privacidad completa, en la app y en la web |
| Revocar y borrar los datos | Sí | También una página web para pedir el borrado |
| Bloquear | Sí | Sí |
| Reportar | Basta con escribir al dueño | Sí, dentro de la app, con alguien que responda |
| Menores | Solo mayores de edad o, al menos, 14 años | Empezar con 18+ (7.3) |
| Registro ante la ANPD | [NC], ver 7.2 | Sí |
| Reglas de Google Play | No aplican si no se distribuye ahí | Sí |

**Instalar fuera de Play:** desde 2027 la verificación de desarrolladores se extiende a todo el mundo. La distribución limitada para estudiantes admite **hasta 50 dispositivos** sin verificar identidad ([Android](https://developer.android.com/developer-verification/guides?hl=en)). [O]

### 7.2 Perú: Ley 29733 y su reglamento (D.S. 016-2024-JUS)

Texto leído en el [reglamento oficial](https://cdn.www.gob.pe/uploads/document/file/7756037/6554453-reglamento-de-la-ley-n-29733.pdf) y en la [ley publicada en 2011](https://leyes.congreso.gob.pe/Documentos/Leyes/29733.pdf). [O] salvo indicación. No comprobé si la ley tuvo cambios posteriores en los artículos citados.

| Artículo | Qué dice | Qué implica aquí |
|---|---|---|
| Reglamento V.5.1 | No se aplica al tratamiento por personas naturales para fines **exclusivamente** domésticos, personales o de su vida privada o familiar | Podría cubrir el uso entre pocos amigos. Que cubra a quien opera un servidor con datos de otros es interpretación mía [NC] |
| III.4 y III.6 | Los «hábitos personales» son datos personales; los de «la esfera más íntima» y la salud son **sensibles** | Un historial de sueño podría acabar como dato sensible. Otro motivo para no crearlo [P] |
| 10 | Revocar en cualquier momento, sin justificar, con un medio fácil, rápido y gratuito; hasta 10 días para adecuar los tratamientos | Aquí es inmediato |
| 18 a 21; ley, 15 | Enviar datos a otro país exige nivel adecuado o garantías; la ley exceptúa, entre otros, el consentimiento informado. Debe comunicarse a la autoridad | Google y un servidor en la nube implican salida de datos: hay que decirlo y pedir consentimiento. No encontré una lista peruana de países adecuados [NC] |
| 34 | Avisar a la autoridad en **48 horas** si el incidente es grande, afecta a muchas personas o a datos sensibles, o causa un perjuicio evidente; y a los afectados si toca otros derechos | Tener escrito el procedimiento antes de publicar |
| 37 | Oficial de datos personales si se tratan grandes volúmenes o datos sensibles. Para microempresas y equivalentes, desde 4 años después de publicarse (30-11-2028) | No parece exigible al inicio si no hay datos sensibles [NC] |
| 42 | Inscribir los bancos de datos, también las personas naturales | Trámite antes de publicar. No inscribir es infracción leve (art. 132.4) |
| 46 y 47 | Control de accesos, registros por al menos **2 años** y documento de seguridad | Ver el conflicto de 6.5 |
| 69 | Plazos: 8 días para información, 20 para acceso, 10 para rectificación, cancelación u oposición (días hábiles) | Un botón de borrar y otro de descargar evitan el trámite manual |

El reglamento rige desde los 120 días calendario siguientes a su publicación del 30-11-2024, es decir, fin de marzo de 2025; las fuentes secundarias dudan entre el 30 y el 31. Hoy está vigente.

**Acoso.** El artículo 151-A del Código Penal sanciona con 1 a 4 años a quien vigila, hostiga o busca contacto sin consentimiento alterando la vida cotidiana, también mediante tecnologías. Sube a 4 a 7 años, entre otros casos, si hubo relación de pareja, dependencia o subordinación, o en un marco laboral o educativo ([D. Leg. 1410, El Peruano](https://busquedas.elperuano.pe/dispositivo/NL/1690482-3)). [O] en su texto de 2018; no comprobé cambios posteriores. Para la app significa que el registro de quien recibe puede ser evidencia y que los términos deben prohibir este uso.

### 7.3 Menores

- De 14 a 17 años pueden consentir por sí mismos si la información está en lenguaje comprensible; por debajo de 14, consienten madre, padre o tutor. En servicios digitales hay que hacer «esfuerzos razonables» para verificar la identidad de quien consiente (arts. 22 y 25). [O]
- **Recomendación** [P]: publicar primero para 18+. Abrir a 14-17 más tarde, con vínculos solo por QR en persona y sin voz. No ofrecer la app como control parental: activaría la política de vigilancia de Play.

### 7.4 Google Play [O]

| Política | Exige | Aplicación |
|---|---|---|
| [Contenido de usuarios](https://support.google.com/googleplay/android-developer/answer/9876937?hl=en) | Aceptar términos antes de crear contenido, moderar, sistema para reportar y bloquear, y actuar. En la interacción uno a uno pide expresamente bloquear usuarios | Un texto en la alarma cuenta, a mi juicio, como contenido de usuario |
| [Stalkerware](https://support.google.com/googleplay/android-developer/answer/9888380?hl=en) | No recoger y transmitir datos de una persona a otra para vigilarla | Limitarse a la sección 4 y no anunciar la app para «controlar» a nadie |
| [Datos de usuario](https://support.google.com/googleplay/android-developer/answer/10144311?hl=en) | Política de privacidad, ficha de seguridad de datos, aviso destacado cuando el uso no sea evidente | Explicar que otra persona puede hacer sonar el celular en segundo plano |
| [Borrado de cuenta](https://support.google.com/googleplay/android-developer/answer/13327111?hl=en) | Desde la app **y** desde una web | Congelar la cuenta no vale como borrarla |
| [Permisos sensibles](https://support.google.com/googleplay/android-developer/answer/16558241?hl=en) | `USE_EXACT_ALARM` solo si es función central; la pantalla completa se concede de forma automática a apps de alarma o llamada | La app encaja como alarma: declararla así |
| [Seguridad infantil](https://support.google.com/googleplay/android-developer/answer/14747720?hl=en) | Se aplica a apps de chat anónimo o aleatorio y a las declaradas «Social» o «Citas» | Publicarla en una categoría de herramientas, sin chat ni descubrimiento de personas |

No revisé las reglas de la App Store: depende de si se hace versión para iPhone.

---

## 8. Requisitos comprobables

**V1** = primera versión, incluso entre amigos. **PUB** = antes de publicar. «Rechazo» significa que el servidor responde con error y que **el celular no suena**.

### Permisos

| N.º | Requisito | Prioridad | Cómo se prueba |
|---|---|---|---|
| **S1** | Sin permiso vigente de quien recibe para esa persona y ese sentido, nada suena | V1 | API: C sin vínculo, y A con vínculo solo en sentido contrario, piden despertar a B. Rechazo en ambos |
| **S2** | Servidor y celular comprueban permiso, pausa, horario, vencimiento y límites por separado | V1 | Inyectar en el celular un aviso válido de un vínculo borrado en local: no suena. Llamar a la API saltándose la web: rechazo |
| **S3** | Ampliar permisos o aceptar vínculos exige huella o PIN en el celular que suena. No se puede desde la web | V1 | Cancelar la huella: nada cambia. Enviar la petición con una sesión web: rechazo |
| **S4** | Pausar, bloquear y revocar no pide clave y tiene efecto local en menos de 1 s, sin internet | V1 | Modo avión, bloquear a A, lanzar una alarma de A guardada: no suena. Al volver la red, el servidor queda igual en menos de 1 min |
| **S5** | «Despertar ahora» solo suena de 05:00 a 22:00, hora de quien recibe, salvo que cambie el horario | V1 | Probar 04:59, 05:00, 21:59 y 22:00, y con otra zona horaria |
| **S6** | Una alarma fuera de horario o repetida no suena sin aceptación expresa | V1 | Crear para las 03:00 sin aceptar: no suena. Aceptar: suena |
| **S7** | Límites: 3 al día por persona, 5 min entre intentos, 30 min tras «Ya estoy despierto», 6 al día por celular | V1 | Pruebas de borde y 20 peticiones simultáneas: solo pasa una |
| **S8** | El permiso caduca a los 90 días, o a lo elegido; el recordatorio llega solo a quien recibe | V1 | Adelantar el reloj del servidor: rechazo al vencer y aviso 7 días antes |
| **S9** | En un grupo, cada persona suena solo si autorizó a quien creó la alarma | V1 si hay grupos | Grupo de 3 con uno sin autorizar: no suena en ese celular |

### Vinculación

| N.º | Requisito | Prioridad | Cómo se prueba |
|---|---|---|---|
| **S10** | Invitación de un solo uso: 10 min para QR y código, 24 h para enlace, cancelable | V1 | Reusar, usar vencida y usar cancelada: el mismo error. Dos usos simultáneos: gana uno |
| **S11** | El vínculo no se activa hasta que los dos confirman | V1 | Aceptar solo en B y pedir despertar: rechazo |
| **S12** | 5 códigos fallidos en 15 min bloquean cuenta e IP | V1 | Script con 6 intentos: el sexto falla aunque el código sea correcto |
| **S13** | El código de amigo y el de web no son intercambiables, y abrir un enlace nunca acepta nada | V1 | Leer cada uno en el lector contrario: rechazo explicado. Abrir el enlace: solo pantalla de confirmación |
| **S14** | Al sonar aparece el nombre que puso quien recibe | V1 | A se cambia el nombre a «Mamá»: en B sigue el nombre local |
| **S15** | Recordatorio del vínculo a las 24 h y 7 días, y lista visible de quién puede hacer sonar el celular | V1 | Adelantar el reloj; revisar la pantalla principal |
| **S16** | El número de 2 cifras coincide en ambos y hay que elegirlo entre tres | PUB | Elegir uno equivocado anula la invitación |

### Estado y privacidad

| N.º | Requisito | Prioridad | Cómo se prueba |
|---|---|---|---|
| **S17** | Quien despierta solo recibe los estados de 4.1 | V1 | Comparar **la respuesta de la API**, no solo la pantalla, con una lista cerrada de campos. Sin horas de apagado ni última señal |
| **S18** | Pausa, bloqueo, revocación, caducidad y falta de permisos dan una respuesta idéntica | V1 | Comparar código, cuerpo y tiempo de respuesta en los cinco casos |
| **S19** | Ningún aviso a quien despierta en el momento de revocar, pausar o bloquear | V1 | Revocar y vigilar 10 min su celular y su web: nada. La alarma futura avisa 2 h antes de su hora (si faltan menos de 2 h, avisa enseguida: es la única excepción) |
| **S20** | Todo intento termina en un resultado visible: si no llega, se dice al minuto | V1 | Celular apagado: «No ha llegado. Llámale» en 60 s como máximo |
| **S21** | «Sonando» solo aparece si el celular lo confirmó | V1 | Quitar el permiso de notificaciones: nunca aparece «Sonando» |
| **S22** | El resultado se oculta a las 2 h y se borra a las 24 h; las repetidas no dan detalle | V1 | Consultar la API a las 2 h y la base a las 24 h |
| **S23** | Quien recibe tiene un registro de 30 días que nadie más puede borrar | V1 | A borra su alarma y su cuenta: el registro de B sigue |

### Apagado

| N.º | Requisito | Prioridad | Cómo se prueba |
|---|---|---|---|
| **S24** | Apagar con un toque, sin desbloquear ni tener red, en menos de 1 s | V1 | Redmi 12 bloqueado y en modo avión, 20 repeticiones |
| **S25** | Tope de 2 min por ronda y 3 rondas, controlado en el celular | V1 | No tocar nada y cortar la red: silencio a los 2 min; fin a los 12 min |
| **S26** | Volumen gradual y con el máximo de quien recibe; se restaura el anterior | V1 | Enviar un volumen desde la API: se ignora. Medir antes y después, con y sin audífonos |
| **S27** | Durante una llamada no suena encima | V1 | Llamada real entre dos celulares: solo notificación. **No** probar llamando a emergencias |
| **S28** | «Cortar todo» pausa a todos, cancela alarmas ajenas y cierra las sesiones web | V1 | Con 2 personas y una sesión web: todo cesa; restaurar pide huella o PIN |
| **S29** | Con Android Auto no suena | PUB | Unidad de prueba o simulador de Android Auto |
| **S30** | Tras reiniciar y sin desbloquear, la alarma aceptada suena y no muestra el texto | V1 | Reiniciar con alarma a 5 min; revisar que el almacenamiento de dispositivo no tenga textos ni tokens |

### Técnica

| N.º | Requisito | Prioridad | Cómo se prueba |
|---|---|---|---|
| **S31** | Toda ruta de la API comprueba sesión y propiedad del recurso | V1 | Prueba automática: cada ruta con sesión ajena y sin sesión. Una ruta nueva sin prueba hace fallar la compilación |
| **S32** | Ningún secreto en la app, la web ni git; la credencial de FCM vive solo en el servidor | V1 | Buscar en el APK descompilado, el paquete web y el historial de git |
| **S33** | Un aviso repetido no suena dos veces y uno vencido (10 min) no suena | V1 | Enviar dos veces el mismo; entregar otro tras 11 min sin red: solo notificación |
| **S34** | El aviso de FCM no lleva texto ni nombres; si falla la descarga, suena igual | V1 | Inspeccionar el contenido; cortar el servidor tras enviar |
| **S35** | Registro de FCM eliminado al cerrar sesión y al fallar por `UNREGISTERED` | V1 | Cerrar sesión e intentar despertar: no suena en ese celular |
| **S36** | Sesión web con cookie protegida, caducidad, lista de sesiones y cierre remoto | V1 si hay web | Revisar cabeceras; cerrar desde el celular: la siguiente petición web falla |
| **S37** | El texto se trata como texto plano, con 140 caracteres máximo comprobados en el servidor | V1 | Enviar HTML, script, enlace y 141 caracteres |
| **S38** | Entrar en un celular nuevo suspende los permisos de esa cuenta sobre otros | V1 | A entra en otro celular: rechazo hasta que B lo confirme |
| **S39** | Cancelar solo aparece como hecho cuando el celular lo confirma | V1 | Celular sin red: «Cancelación pendiente: aún puede sonar» |
| **S40** | Pantallas de permiso protegidas contra superposición; componentes no exportados | PUB | App de prueba que dibuja encima; revisión del manifiesto |
| **S41** | Los registros del servidor no contienen textos, nombres, códigos ni tokens | V1 | Enviar una marca única en el texto y buscarla en los registros |

### Datos, ley y tienda

| N.º | Requisito | Prioridad | Cómo se prueba |
|---|---|---|---|
| **S42** | Pantalla que explica qué se guarda, dónde, por cuánto tiempo y que el servidor puede leer los textos | V1 | Una persona ajena al proyecto lo explica con sus palabras |
| **S43** | Eliminar la cuenta borra datos en el servidor y corta los vínculos | V1 | Consultar la base después: sin filas del usuario |
| **S44** | Borrado automático según 6.5 | V1 | Datos de prueba envejecidos; ejecutar la limpieza y contar |
| **S45** | Bloquear impide despertar, escribir y volver a invitar | V1 | Tras bloquear, A lo intenta por los tres medios: rechazo |
| **S46** | Reportar desde la alarma y desde el registro, con seguimiento | PUB | Enviar un reporte y comprobar que llega con lo que B eligió incluir |
| **S47** | Términos aceptados antes del primer mensaje; prohíben acosar, vigilar y sancionar a empleados o alumnos | PUB | Cuenta nueva: no puede escribir sin aceptar |
| **S48** | Política de privacidad, web de borrado y ficha de datos coherentes entre sí | PUB | Lista de comprobación contra 6.5 y el tráfico real de la app |
| **S49** | Control de edad 18+ | PUB | Fecha menor de 18: no crea la cuenta ni guarda la fecha |
| **S50** | Inscripción del banco de datos y comunicación de la salida de datos del país | PUB | Constancias de la ANPD |
| **S51** | Procedimiento de incidentes de 48 h y documento de seguridad | PUB | Simulacro con fecha y resultado anotados |
| **S52** | Ayuda dentro de la app para casos de acoso, con canales peruanos verificados | PUB | Llamar o abrir cada canal antes de publicar |

**Si hay que recortar la primera versión**, el mínimo que no se negocia es: S1, S2, S3, S4, S5, S7, S11, S17, S18, S20, S24, S25, S31, S32 y S33. Grupos y repetición pueden esperar.

---

## 9. Lo que no pude confirmar

- **Comportamiento real en el Redmi 12:** botón de apagar con pantalla bloqueada, salida del sonido con audífonos, arranque tras reiniciar y supervivencia de la app en segundo plano. Solo se resuelve probando.
- **Si la excepción doméstica de la ley cubre** un servidor propio con datos de amigos, y cómo se concilian los 2 años de registros con el borrado temprano. Requiere consulta legal o a la ANPD.
- **Lista peruana de países con nivel adecuado:** no la encontré.
- **Cambios posteriores** a la Ley 29733 (2011) y al artículo 151-A (2018) en los puntos citados. En junio de 2026 hubo además una propuesta peruana sobre violencia digital ([MIMP](https://www.gob.pe/institucion/mimp/noticias/1401547-mimp-impulsa-avances-para-enfrentar-la-violencia-en-entornos-digitales)) [T]; no sé si llegó a ser ley.
- **Guía de eSafety sobre control coercitivo (nov. 2026):** existe y es la más cercana al tema, pero su web bloqueó la lectura. Conviene abrirla a mano: [guía](https://www.esafety.gov.au/sites/default/files/2026-11/safety-by-design-guide-preventing-coercive-control.pdf).
- **Los valores marcados [P]** (horario, límites, tiempos, volumen) no salen de un estudio. Hay que probarlos con 3 a 5 amigos durante dos semanas y ajustar.
- **Casos públicos de abuso en apps que ponen alarmas a otra persona:** no encontré ninguno documentado. Las lecciones vienen de timbres, luces y apps de ubicación.
