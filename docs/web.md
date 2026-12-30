# Web: abrirla y probarla

Sirve para despertar a otros desde un navegador. No recibe alarmas (D59: la app va primero). El protocolo está en `contract/README.md`.

## Abrirla en local
```
npm run dev      servidor en 8797
npm run web      la web en http://localhost:5173
```
Usa `localhost`, no `127.0.0.1`: la cookie de sesión lo exige. Para tener un amigo que suene, crea una invitación en la web y pasa su código: `npm run dev -- --friend XXXX-XXXX`. Otros puertos: `WEB_PORT` y `API_URL`; el origen nuevo se añade a `ALLOWED_ORIGINS` del servidor.

## Probarla
```
npm run web:test    lógica (1 segundo)
npm run web:e2e     recorridos en Chrome contra el servidor real, en memoria (unos 4 minutos)
```
Los recorridos usan el Chrome instalado y sus propios puertos (5391, 8891 y 8892). Con `SHOTS=1`, `e2e/look.spec.ts` rehace `web/capturas/`. `e2e/world.ts` monta el servidor y los celulares simulados, y adelanta el reloj.

## Dónde está cada cosa
| Archivo | Contiene |
|---|---|
| `src/brand.ts`, `src/theme.css`, `src/texts.ts` | Nombre, colores y todos los textos. Los iconos salen de `node scripts/icons.ts` |
| `src/logic/` | Reglas sin navegador ni red: fechas, estados, códigos, grupos |
| `src/api.ts`, `src/store.ts` | Peticiones según el contrato, estado y canal en vivo |
| `src/screens/`, `src/ui/` | Pantallas y piezas |
| `vite.config.ts` | Manifiesto, service worker y encabezados de seguridad (`dist/_headers`) |

## Reglas que no se ven
- El estado siempre es el del servidor. Lo que llega en vivo gana a una respuesta que venía en camino.
- En `localStorage` solo hay tema, color, reloj, si hubo sesión, grupos y nombres propios. Los mensajes viven en memoria; ninguna respuesta del servidor se guarda.
- El service worker guarda la página, nunca `/v1/`.

## Publicarla
`npm run web:build` deja `web/dist`, y el Worker la sirve desde su mismo origen (`assets` en `server/wrangler.jsonc`). `npm run web:worker` lo comprueba en local con workerd y Chrome.
