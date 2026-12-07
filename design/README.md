# Vox design prototype

`prototype.html` is a clickable browser mock-up of the green-phosphor cogitator look (splash with spinning eagle, channels, chat,
Auspex radar, Cogitator Rites, Vox-Link call). Open it in a browser: `xdg-open design/prototype.html`.

Review shortcuts (add to the URL): `#splash #channels #mesh #chat #sent #auspex #rites #relay #purge #call`.

- `eagle.py` generates the eagle as SVG paths (`eagle.svg`, `eagle.json`); the apps will use the same paths.
- `prototype.src.html` + `build_prototype.py` rebuild `prototype.html` (the eagle is inlined).
- Fonts (Google Fonts, OFL): Cinzel, UnifrakturMaguntia, IM Fell English, VT323.
