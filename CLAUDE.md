# RingAwake

Un amigo autorizado crea una alarma y suena en tu celular. Recibe Android; despiertan Android y web.

## Antes de trabajar
- `docs/decisiones.md` manda sobre los informes de `docs/investigacion/`.

## Estructura
- `contract/`: esquemas, tabla de estados y vectores de prueba. Un solo dueño a la vez.
- `server/`: lógica pura y adaptadores para Cloudflare y Node.
- `web/`: React.
- `android/`: `core` (Kotlin sin Android: motor y reglas), `ring` (sonar; sin red), `sync` (red y FCM; no decide si algo suena), `app` (Compose), `lab` (app de laboratorio).
- `tools/`: dobles y guiones de prueba.

## Reglas
- Nunca un fallo silencioso: ningún estado puede afirmar algo que el celular no confirmó.
- Apagar es siempre un toque y no espera a la red.
- El tiempo actual entra como parámetro o reloj inyectado, nunca suelto en la lógica.
- Código, identificadores, comentarios y commits en inglés; `docs/` y textos de la interfaz en español. Sin emojis en la interfaz.
- Sin nombres, textos, códigos ni tokens en los registros. Ningún secreto en el repositorio.
