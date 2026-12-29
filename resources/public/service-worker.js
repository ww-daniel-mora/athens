// Answers one request: the one that opens Athens. It asks the server, and shows the
// page below when the server cannot be reached. It keeps no notes and no answers of
// the server on the device, and leaves every other request alone.

// The first graph, and each of the others.
const start = new URL('./', self.location).pathname;
const opensAthens = path => path.startsWith(start) && /^(g\/[a-z0-9]+\/?)?$/.test(path.slice(start.length));

// What a proxy in front of the server answers while the server is away.
const away = [502, 503, 504];

const page = `<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="theme-color" content="#F6F6F6">
<title>Athens</title>
<style>
  /* background.floor, foreground.primary and brand of the app's own theme. */
  :root { color-scheme: light; --floor: #F6F6F6; --text: hsla(0, 0%, 0%, 0.87); --button: #0071DB; --on-button: #fff }
  :root.dark { color-scheme: dark; --floor: #1A1A1A; --text: hsla(0, 0%, 100%, 0.83); --button: #498eda; --on-button: #000 }
  body { margin: 0; min-height: 100vh; min-height: 100dvh; display: grid; place-items: center;
         background: var(--floor); color: var(--text); font: 1rem/1.5 system-ui, sans-serif }
  main { max-width: 24rem; padding: 2rem; text-align: center }
  h1 { font-size: 1.25rem; margin: 0 0 .5rem }
  p { margin: 0 0 1.5rem }
  button { min-height: 44px; padding: 0 1.25rem; border: 0; border-radius: .5rem;
           background: var(--button); color: var(--on-button); font: inherit; font-weight: 600; cursor: pointer }
  button:focus-visible { outline: 3px solid var(--button); outline-offset: 3px }
</style>
</head>
<body>
<main>
<h1>Athens cannot reach its server</h1>
<p>Your notes are on the server. Athens opens by itself when the server answers.</p>
<button type="button">Try again</button>
</main>
<script>
  // The theme that was chosen in Athens, where athens.db keeps it.
  try {
    if (JSON.parse(localStorage.getItem(':athens/persist'))['~:theme/dark']) {
      document.documentElement.classList.add('dark');
      document.querySelector('meta[name="theme-color"]').content = '#1A1A1A';
    }
  } catch {}

  const open = () => location.reload();
  // Any other answer is worth showing, such as the redirect or the refusal of a
  // login page in front of the server.
  const look = () => fetch('./', { redirect: 'manual', cache: 'no-store' })
    .then(answer => { if (!${JSON.stringify(away)}.includes(answer.status)) open(); }, () => {});
  document.querySelector('button').addEventListener('click', open);
  addEventListener('online', look);
  setInterval(look, 5000);
</script>
</body>
</html>`;

const unreachable = () => new Response(page, {
  status: 503,
  headers: {
    'Content-Type': 'text/html; charset=utf-8',
    'Content-Security-Policy':
      "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'self'",
  },
});

const open = async request => {
  try {
    const answer = await fetch(request);
    return away.includes(answer.status) ? unreachable() : answer;
  } catch {
    return unreachable();
  }
};

self.addEventListener('install', () => self.skipWaiting());

self.addEventListener('fetch', event => {
  const { request } = event;
  if (request.mode === 'navigate' && request.method === 'GET' && opensAthens(new URL(request.url).pathname)) {
    event.respondWith(open(request));
  }
});
