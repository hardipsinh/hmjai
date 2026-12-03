# HMJ AI interface

The implementation follows the supplied concrete direction: a 260px navy rail, true white chat surface, muted teal action color, restrained serif welcome heading and offline system sans UI. This is a functional local chat workspace rather than a marketing page.

## Design inventory

- Colors: navy `#142b35`, teal `#22695f`, true white `#ffffff`, body ink `#263c43`, light borders `#e4e9e8`.
- Fonts: system sans controls/body, Georgia welcome heading and code-native monogram. No remote fonts or media requests.
- Primary surface: navigation rail, breadcrumb header, open welcome area, three understated suggested prompts, service state callout, one composer.
- Chat state: distinct user/assistant rows, readable Markdown, final JSON block, dated citations, response details drawer.
- Secondary surfaces: knowledge drawer, URL ingestion state, schema editor inside composer; search and delete in real conversation history.
- Administration: Settings opens a dedicated drawer with local executable/GGUF paths, bounded runtime controls, persisted configuration save, separate activation and stop actions, model fingerprint copying, and live runtime state. This surface was added for the user's later administration requirement using the existing drawer and form system.
- Responsive: navigation slides behind an accessible labeled control on small screens, suggestions become rows, composer remains visible, drawers use available viewport width.
- Motion: subtle hover transitions and thinking dots only; reduced motion is respected.

## Concept-generation limitation

The frontend-app-builder skill requests Image Gen concept generation and concept-to-render comparison. The active tool inventory does not provide Image Gen. No concept image was fabricated. Implementation therefore uses the explicit visual brief supplied by the parent task. A concept-to-screenshot fidelity claim cannot be made. Root task performs actual browser visual QA and records screenshot evidence separately.

## Data and security behavior

The UI has no seeded history or fabricated generation. All history, service status, source and output information comes from the backend. Offline mode is selected by default. Markdown raw HTML is never enabled, links accept HTTP/HTTPS only, remote images are represented as text to prevent implicit network requests from responses. JSON output appears only after a final result event. Each request has a generation guard; Stop, navigation and New conversation invalidate older stream writes. Stop also sends server cancellation when the request ID is available.

## Local commands

`npm ci`, `npm test`, `npm run typecheck`, `npm run build`, `npm run dev`. Development uses same-origin `/api` proxy to `http://127.0.0.1:8080`. Production assets require the backend/static server to serve the built files with the same-origin API.
