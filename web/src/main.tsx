import './no-eval.ts';
import { createRoot } from 'react-dom/client';
import { App } from './app.tsx';
import { keepShell } from './install.ts';
import { readSecret } from './logic/secret.ts';
import { applyPrefs } from './prefs.ts';
import { PATHS, go } from './router.ts';
import { listen, start } from './store.ts';
import './theme.css';
import './styles.css';

/** The secret of an invitation does not stay in the address nor in the history of the browser. */
function takeSecret(): boolean {
  const secret = location.pathname === PATHS.invitation ? readSecret(location.hash) : null;
  if (secret) go(PATHS.invitation, { replace: true, state: { secret: secret.text } });
  return secret !== null;
}
takeSecret();
// Another link opened in the same tab.
addEventListener('hashchange', () => { if (takeSecret()) location.reload(); });

applyPrefs();
createRoot(document.getElementById('root')!).render(<App />);
listen();
void start();
keepShell();
