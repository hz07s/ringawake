# Decisiones

Manda sobre los informes de `investigacion/`. Si algo resulta inviable, se anota aquí el cambio y su motivo. Fecha inicial: 2026-12-29.

**Quién es quién:** *quien recibe* es el dueño del celular que suena; *quien despierta* es la persona autorizada.
Las marcadas con (*) son propuestas todavía sin confirmar.

## Tecnología

| # | Decisión | Motivo |
|---|---|---|
| D1 | Android nativo: Kotlin y Compose, mínimo API 28, objetivo 37 | Lo difícil (sonar, pantalla bloqueada, arranque) es nativo con cualquier pila |
| D2 | Web en React, TypeScript y Vite | Quien despierta no necesita instalar nada, y cubre iPhone |
| D3 | Cloudflare Workers con un Durable Object por persona, sin D1. La lógica también corre en Node para probar sin cuenta | El objeto de quien recibe comprueba el permiso y guarda la alarma en una sola operación |
| D4 | FCM v1 aislado en `PushSender` y `PushReceiver` | La v2 sigue en vista previa |
| D5 | iPhone solo por la web en la primera versión. La web lo dice **antes** de vincular | Recibir en iPhone cuesta 99 USD al año y no está documentado por Apple |
| D6 | Primero, una app de laboratorio que suene en el Redmi 12. La interfaz definitiva espera a esa prueba; el diseño, el contrato y el servidor avanzan mientras tanto | Es el mayor riesgo del proyecto |

## Donde los informes se contradicen

| # | Tema | Decisión |
|---|---|---|
| D7 | Qué lleva el mensaje de FCM | Todo lo necesario para sonar (ids, versión, hora, tipo, vencimiento) y **nada de nombres ni textos**. El nombre sale del vínculo guardado en el celular; el texto se descarga aparte. Si la descarga falla, suena igual |
| D8 | Caducidad del permiso | Solo caduca tras **90 días sin usarse**, con aviso a quien recibe 7 días antes y renovación con un toque. También se puede elegir «Solo 24 horas» o «7 días». Una caducidad fija rompería en silencio el caso principal |
| D9 | Horario inicial | 05:00 a 22:00, hora de quien recibe. Ajustable |
| D10 | Voz | Sin grabaciones en la primera versión. El celular lee en voz alta una frase fija («Ana quiere despertarte. Son las 6:40»). Leer también el texto del amigo es un permiso por persona, apagado de fábrica: suena ante terceros |
| D11 | Reto para apagar | Apagar es **siempre un toque**, sin reto. Lo que evita volver a dormirse es la segunda comprobación (D12). Un reto opcional, solo si lo elige quien recibe, queda para después |
| D12 | «La apagó» no es «está despierto» | Al apagar aparece «Ya estoy despierto». Si no lo toca, a los 5 minutos pregunta «¿Sigues despierto?»; sin respuesta en 60 s, vuelve a sonar. Máximo 2 comprobaciones por despertar |
| D13 | Insistencia | 3 rondas de 2 minutos con 1 de pausa, automáticas. Quien recibe puede cambiarla. Después: «Sonó y nadie la apagó» |
| D14 | Salida de emergencia | En la pantalla de alarma, «Silenciar a Ana hasta mañana»: corta todo, también la segunda comprobación. Quien despierta ve «La apagó» y, si insiste, «No disponible ahora» |
| D15 | Horas en el estado | Quien despierta ve el paso actual sin horas exactas de apagado. El resultado se oculta a las 2 h y se borra a las 24 h |
| D16 | Aviso de que una alarma futura ya no sonará | En la lista cambia enseguida a «No disponible ahora». La notificación llega a las 21:00 de la noche anterior o 2 horas antes, lo que ocurra primero (hora de quien despierta); si ese momento ya pasó, enseguida. Solo 2 horas antes sería de madrugada y nadie la vería |
| D17 | Pedir ayuda a otro amigo | Sale de la primera versión: diría a quien despierta con quién más está vinculado el otro. Volverá con un contacto de respaldo elegido por quien recibe. En la primera versión queda «Llamar», con el número guardado solo en el celular de quien llama |
| D18 | Repetir por días | Fuera de la primera versión. El contrato le reserva lugar |
| D19 | Alarma para varios | Sí: una alarma independiente por persona, con `group_id`. Solo quien la creó ve el resultado de cada uno |
| D20 | Código para vincular | QR, 10 minutos y se renueva solo; código escrito, 1 hora (*); enlace, 24 horas. Un código de 10 minutos falla cuando el amigo está lejos, y la confirmación de ambos ya protege |
| D21 | Posponer | No hay en alarmas de amigos |

## Producto

| # | Decisión |
|---|---|
| D22 | El permiso va por persona y en un solo sentido. Reducir se puede siempre, sin clave ni internet; ampliar, solo en el celular que suena y con huella o PIN |
| D23 | Servidor y celular comprueban el permiso por separado. Ante la duda gana lo más restrictivo, y quien despierta lo sabe |
| D24 | Límites iniciales de «despertar ahora»: 3 al día por persona, 5 minutos entre intentos, 30 minutos tras «Ya estoy despierto», 6 al día por celular |
| D25 | Todo ajuste de gusto o costumbre lo decide quien recibe, con un buen valor inicial. Reloj de 24 h |
| D26 | Nombre provisional: **WakeKnock** (*). El identificador de Android se decide antes de repartir la primera versión: cambiarlo después obliga a reinstalar |
| D27 | La app avisa de que, para algo importante, se ponga también la alarma propia. No se presenta como garantía |
| D28 | Requisitos de seguridad: los S1 a S52 del informe 03, con estos cambios: S8 (D8), S10 (D20), S19 (D16), S25 (3 rondas de 2 min con 1 de pausa: silencio a los 8 min) |

## Estados que ve quien despierta

Única lista válida para contrato, servidor, web y app. Cada uno sale de una confirmación del celular, salvo los marcados (S), que deduce el servidor.

| Estado | Texto |
|---|---|
| `sent` (S) | Enviando |
| `awaiting_approval` (S) | Esperando que la acepte |
| `stored` | Lista en su celular |
| `ringing` | Sonando |
| `paused_between_rounds` | Nadie la apagó todavía. Volverá a sonar |
| `stopped` | La apagó. Aún no ha confirmado que despertó |
| `awake` | Confirmó que despertó |
| `no_answer` | Sonó y nadie la apagó. Llámale |
| `late` (S) | No ha llegado. Llámale (al minuto, en «despertar ahora»; todavía puede sonar) |
| `not_delivered` (S) | No llegó. Ya no sonará |
| `unconfirmed` (S) | Debió sonar, pero su celular no lo confirma. Llámale |
| `not_rung` | No sonó. Llámale (sin decir el motivo a quien despierta) |
| `cancel_pending` (S) | Cancelación pendiente: aún puede sonar |
| `cancelled` | Cancelada |
| `unavailable` (S) | No disponible ahora |

## Lo que no se puede prometer
- «Despertar ahora» depende de que llegue el mensaje. Si no hay confirmación en 60 s, se dice y se ofrece llamar.
- No suena con el celular apagado, la app detenida a la fuerza o No molestar en «Silencio total».
- La app no puede impedir que alguien presione a otra persona, en persona, para vincularse.

## Diseño (2026-12-29)

| # | Decisión |
|---|---|
| D29 | Debajo de «La apagó» no se dice que el celular volverá a preguntar: quien usó «Silenciar» quedaría delatado al no volver a sonar |
| D30 | La pantalla de alarma no lleva «Bloquear», para no tocarlo medio dormido. Está en la ficha del amigo y en el registro |
| D31 | En la web de computadora, cuando un estado dice «Llámale», se añade «El número está solo en tu celular». La web no guarda teléfonos |

## Tras construir el servidor (2026-12-29)

| # | Decisión |
|---|---|
| D32 | «Silenciar» y «Apagar» se ven igual, pero quien insista a los 5 minutos verá «No disponible ahora» y puede sospechar. Se acepta: ese texto también sale por otras causas, y ocultarlo del todo exigiría mentir |
| D33 | Fuera del horario, «despertar ahora» se rechaza y «a una hora» pide aceptación. Una alarma ya guardada no se puede editar hacia fuera del horario: hay que crear otra |
| D34 | Suena un solo celular por persona, el último Android que entró. **Cambia** el informe 02, que proponía ambos |
| D35 | Un celular sin bloqueo de pantalla no puede dar ni ampliar permisos; la app pide activarlo. Android 9 y 10: ver «Aprobar con huella» en `contract/README.md` |
| D36 | Passkeys y atestación de Keystore, antes de publicar. Hasta entonces, quien solo usa la web y pierde su sesión pierde la cuenta y debe vincularse otra vez |

## Cambio de rumbo del dueño (2026-12-29)

| # | Decisión |
|---|---|
| D37 | Sin temática ni metáforas: ni puertas, ni cuerdas, ni juegos con el nombre. La app debe verse moderna y profesional. Propuesta vigente: `diseno/moderno/` (*) |
| D38 | Es una app de alarmas completa, útil también sin amigos. **Cambia** el alcance anterior. Alarmas propias: repetir por días, saltar solo la próxima, posponer, sonido, volumen gradual y siesta rápida |
| D39 | **Cambia D18:** repetir por días entra en la primera versión para las alarmas propias, guardadas solo en el celular. Las repetidas que pone un amigo piden aceptación (S6) y necesitan ampliar el contrato |
| D40 | Grupos guardados: un atajo para elegir a varios. Estar en un grupo no autoriza a nadie |
| D41 | Actividad: registro propio de 30 días, con las que no sonaron y su motivo. De las que envié, solo lo que permite D15 |
| D42 | Se llama **RingAwake** (lo confirmó el dueño el 2026-12-29). Paquetes `app.ringawake.*` |

## Tras la revisión del servidor (2026-12-29)

| # | Decisión |
|---|---|
| D43 | La web puede cerrar la sesión del celular que suena, con la espera de 24 h ya puesta. Cuando haya passkeys (D36), se prohíbe |
| D44 | Revocar, bloquear, pausar o «Cortar todo» desde cualquier sitio **también calla lo que está sonando** y anula la segunda comprobación. El celular lo trata como «Silenciar» y envía `stopped` |
| D45 | Los 30 minutos tras «Ya estoy despierto» valen solo para «despertar ahora», como dice D24. Aplicarlos a las alarmas a una hora permitía averiguar a qué minuto se despertó alguien |
| D46 | Tras «La apagó» o «Debió sonar» se puede cancelar mientras aún pueda volver a sonar. La respuesta no distingue si la otra persona silenció |
| D47 | Alarmas para uno mismo creadas desde la web: máximo 5 pendientes. Las creadas en el propio celular no tienen tope ni pasan por el servidor |
| D48 | Tope diario de escrituras por cuenta, muy por encima del uso normal, que nunca bloquee eventos del celular, revocar, pausar, bloquear ni cancelar |
| D49 | Alarma guardada con el celular apagado a su hora: `not_rung` con `powered_off`. `expires_at` limita solo el primer inicio. Una pausa con fin descarta solo las alarmas anteriores a ese fin. «Despertar ahora» sin red nunca se guarda para después |
| D50 | Repetir por días puesto por un amigo (D39): cada alarma repetida pide aceptación, vence a los 30 días y quien la puso solo ve «Programada» o «No disponible ahora», nunca el resultado de cada día |
| D51 | Diseño moderno confirmado por el dueño (2026-12-29). Acento **verde azulado** de serie; azul, coral y neutro, en Ajustes |
| D52 | Al revocar o «Cortar todo», lo que nunca llegó a sonar (también lo retenido por una llamada) queda como `cancelled`, no como «La apagó» |
| D53 | «Hasta mañana» es la primera 05:00 que quede a 4 horas o más, hora de quien recibe |
| D54 | «Despertar ahora» puede tardar unos 5 s cuando Android obliga a usar el respaldo; la interfaz no promete que suene al instante |
| D55 | Repetida por un amigo: una revocación o pausa se le muestra a las 21:00 o 2 horas antes de la próxima vez, porque al momento delataría qué pasó ese día. Para no afirmar algo falso, todas llevan siempre la nota «Si deja de estar disponible, puede tardar unas horas en verse aquí». Las de una sola vez siguen cambiando enseguida (D16) |
| D56 | Android conserva su copia del texto cuando el servidor manda `has_text` con `text: null` |
| D57 | **Cambia D55** (lo pidió el dueño): quien recibe elige, en Ajustes, si una alarma repetida que deja de estar disponible se avisa «Al instante» o «Más tarde» (21:00 o 2 horas antes). De serie, «Más tarde», porque es lo que no delata nada. Vale para cualquier causa por igual, y la nota de D55 sigue en todas: así ningún campo dice qué eligió. Pasar a «Al instante» solo se puede en el celular y pide huella; la web solo permite volver a «Más tarde» |
| D58 | Es para cualquier Android, de la versión 9 en adelante, no solo Xiaomi: guía de ajustes por fabricante (Samsung, Xiaomi, Motorola, Honor, Huawei, OPPO, realme, vivo, Tecno, Infinix, Pixel y una general) y pruebas en varias versiones de Android. El Redmi 12 del dueño (HyperOS 2.0.215.0) es el primer celular real, no el único objetivo |
| D59 | Los amigos del dueño usan solo Android: primero la app. La web sigue como control desde la computadora; nada nuevo para iPhone |
| D60 | Antes de rechazar una alarma por falta de permiso, el celular sincroniza una vez. Si no puede (sin red), rechaza: nunca suena sin permiso. Solo espera la alarma que la copia local rechazaría; las permitidas suenan sin esperar al servidor |
| D61 | Enlaces: `https://<web>/i#…` para invitar. El secreto va tras `#`, que no llega al servidor. La app los abre como App Links y también leyendo el QR |
| D62 | Repetir `POST /v1/alarms` con el mismo `request_id` devuelve el estado actual, no el inicial |
| D63 | Las cuentas que solo usan la web pueden desbloquear: nadie puede despertarlas, así que no comparte nada |
| D64 | Fuera de la primera versión: notificaciones web y sincronizar grupos y nombres propios entre equipos |
| D65 | Al aceptarse una invitación, el servidor manda un aviso `sync` a los celulares de quien invitó. Así se entera con la app cerrada y puede confirmar el número antes de que caduque. El contrato no cambia |
| D66 | Los textos no suponen el género de nadie: «Ya desperté», «¿Ya despertaste?», «Confirmó que despertó». Cambia los textos de D12 |
| D67 | Fuera del horario permitido, según la hora de quien despierta, su amigo no aparece como «Listo» en verde, sino «Fuera de su horario» en ámbar. El botón sigue activo: puede estar en otra zona |
| D68 | Durante una llamada, la alarma vibra y muestra su pantalla desde el principio, y suena a los 2 minutos aunque la llamada siga. Antes esperaba 10 minutos y se perdía: quien se duerme hablando no despertaba. Mientras solo vibra no se dice «Sonando» a nadie (*) |
| D69 | Si el celular retira el permiso de alarmas exactas, las que ya estaban puestas quedan con un respaldo inexacto y una notificación lo explica. La app no promete la hora exacta |
| D70 | Con el celular bloqueado se ve el nombre del amigo que despierta, pero no su mensaje. Antes del primer desbloqueo tras reiniciar no se ve ninguno (*) |
| D71 | Un permiso con un modo que la app no conoce se trata como «Preguntarme siempre»: ante la duda gana lo más restrictivo |
