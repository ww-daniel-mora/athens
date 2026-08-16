// Isolated component preview for the plain-React/TSX pieces under
// src/js/components/ (Taskbox, TaskCreationField, TaskTagsInput, etc.) - no
// re-frame/DataScript/shadow-cljs coupling to fight, so a component's
// visual design can be iterated on in milliseconds against a real dev
// server instead of needing a full app login + real task creation to see
// one box change. Run: `yarn ladle`.
//
// stories left at Ladle's own default ("src/**/*.stories.{js,jsx,ts,tsx,mdx}")
// - already matches this project's convention of a `*.stories.tsx` file
// living next to the component it previews.
export default {
  viteConfig: 'vite.config.ladle.mjs',
};
