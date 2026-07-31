import { test as base } from "@playwright/test";

// athens.listeners/prevent-save checks for this variable in local storage
// and will not warn about unsaved changes.
const disableSave = () => window.localStorage.setItem("E2E_IGNORE_SAVE", "true");
export const enableSave = () => window.localStorage.removeItem("E2E_IGNORE_SAVE");

export const test = base.extend({
  page: async ({ page }, run) => {
    // Always disable save and save check on exit, because it needs special handling and
    // would delay every test by 15s.
    // If you want to test it, call `page.evaluate(enableSave)` on your test.
    //
    // Uses addInitScript (not evaluate) because the page starts on about:blank -
    // evaluate would run against that transient context and get destroyed by
    // the test's first real navigation. addInitScript re-runs on every
    // navigation in this page, before the page's own scripts execute.
    await page.addInitScript(disableSave);

    await run(page);
  },
});
