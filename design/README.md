# Design

Screen designs for AndroKern: logo, loader, splash, and every planned screen on phone and tablet
(dark and light themes, portrait and landscape, error and edge states). 63 boards in total, including nine for moving a setup to another device (Phase 7c: send, receive, progress, problems, light theme; phone and tablet).

- `canvas/`: the boards as `*.dc.html` files plus `canvas.json` (board positions and section titles).
  They are plain HTML with inline CSS, so any one of them opens in a browser. They are also a
  Claude Artifacts "design" canvas project, which lays them out on one pannable canvas.
- `tools/`: the Python used to generate the boards (`lib*.py` is the shared kit: palette, phone and
  tablet frames, components), `layout.py` (places boards without overlap), and `measure.py`
  (renders each board in headless Chrome and reports content that spills or is clipped).

## Brand

Logo: hexagon outline with an amber core. Colors: ground `#0E1116`, surface `#151A21`,
shell green `#3DDC97`, core amber `#FFB454`. Light theme accent `#0B7A52`. Fonts: Inter and JetBrains Mono.
The vector source is `assets/branding/logo.svg`.

## Regenerating

The scripts write to a `project/` folder next to them and expect Google Chrome for `measure.py`.
Copy `tools/*.py` to a scratch directory, create `project/`, run the generator scripts, then
`python3 layout.py` and `python3 measure.py`. These are design mockups, not shipped code.
