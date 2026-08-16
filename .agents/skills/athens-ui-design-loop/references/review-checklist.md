# Athens UI review checklist

## Surface inventory

- Inline block or primary page
- Creation and editing
- Saved/read-only state
- Block reference and zoomed view
- Left and right sidebars
- Query table, board, or other aggregate view
- Empty, loading, error, and permission states

## Interaction inventory

- Pointer, keyboard-only, and screen-reader names
- Focus entry, progression, restoration, and escape
- Fast repeated input and interrupted transitions
- Validation near the cause with a recovery path
- Long text, dense metadata, narrow viewport, and zoom
- Dark theme and `prefers-reduced-motion`

## Evidence

- Repository-owned Pencil source and exported review image
- Ladle stories covering the state matrix
- Targeted Playwright behavior test with no fixed delays
- Visual snapshot where layout is material
- Accessibility assertions for changed controls
- Isolated-backend boot check
