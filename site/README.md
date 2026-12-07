# Melodrift's website

A static showcase page with no build step and no third-party JS dependencies. Album covers in the hero halftone gallery load directly in the browser via Apple's CORS-enabled artwork CDN without bundling copyrighted artwork in the repository, and the Content-Security-Policy in the root `vercel.json` restricts all other origins.

- `index.html`, `styles.css`, `boot.js`, `scroll-engine.js`, `closing.js`, `app.js`, `guide.css`: the page. The hero draws full-screen popular song and album posters live in WebGL full-colour halftone particles, followed by a unified single-rAF scroll engine, drawn LoopMix signal path, sideways guide reel, and closing WebGL mesh wordmark.
- `assets/statues/`: the figures, small, in greyscale. The browser reads their brightness to place the dots. Credits are in `third_party/STATUE_PHOTOS.md`.
- `assets/screens/`: real screenshots of Melodrift (`listen.jpg`, `now-playing.jpg`, `library.jpg`).
- `assets/fonts/`: the app's three typefaces as WOFF2, under the SIL Open Font License (`assets/fonts/licenses/`).
- `assets/media/headphones.json`: the app's AutoEq catalogue, for the equaliser bench.
- `robots.txt`, `sitemap.xml`, `.nojekyll`: search-engine indexing configuration for GitHub Pages (`https://melodrift.github.io/`).

`node site/dev.mjs` serves it at http://localhost:4173 and reloads on every saved change. GitHub Pages deploys `site/` via `.github/workflows/pages.yml` and Vercel serves `site/` from `main` via `vercel.json`. See `docs/releasing.md`.
