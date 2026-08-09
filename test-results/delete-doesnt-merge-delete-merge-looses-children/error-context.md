# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: delete-doesnt-merge.spec.ts >> delete-merge-looses-children
- Location: test/e2e/delete-doesnt-merge.spec.ts:17:5

# Error details

```
TimeoutError: page.waitForFunction: Timeout 15000ms exceeded.
```

# Page snapshot

```yaml
- generic [ref=e1]:
  - generic [ref=e4]:
    - region "Notifications, bottom (alt+T)"
    - generic [ref=e5]:
      - generic [ref=e6]:
        - button "Show navigation" [ref=e9] [cursor=pointer]
        - generic:
          - generic:
            - heading [level=2]
        - generic [ref=e12]:
          - button "ET ET" [ref=e13] [cursor=pointer]:
            - generic [ref=e14]:
              - generic [ref=e15]: ET
              - generic [ref=e17]: ET
          - generic [ref=e20]:
            - button "Help" [ref=e21] [cursor=pointer]
            - button "Show right sidebar" [ref=e24] [cursor=pointer]
      - generic [ref=e28]:
        - generic [ref=e31]:
          - generic [ref=e32]:
            - button [ref=e33] [cursor=pointer]
            - button [ref=e37] [cursor=pointer]
            - button [ref=e41] [cursor=pointer]
            - button [ref=e45] [cursor=pointer]
          - generic [ref=e49]:
            - generic [ref=e50]:
              - heading "Shortcuts" [level=2] [ref=e51]
              - button "Toggle Widget" [ref=e52] [cursor=pointer]
            - generic [ref=e57]:
              - button "Welcome" [ref=e59] [cursor=pointer]
              - status [ref=e61]
          - contentinfo [ref=e62]:
            - separator [ref=e63]
            - generic [ref=e64]:
              - generic [ref=e65]:
                - link "Athens" [ref=e66] [cursor=pointer]:
                  - /url: https://github.com/athensresearch/athens/issues/new/choose
                - link "2.1.0-beta.5" [ref=e67] [cursor=pointer]:
                  - /url: https://github.com/athensresearch/athens/blob/master/CHANGELOG.md
              - generic [ref=e68]:
                - button [ref=e69] [cursor=pointer]
                - button [ref=e72] [cursor=pointer]
        - article [ref=e76]:
          - generic [ref=e78]:
            - heading [level=1] [ref=e79]:
              - textbox [ref=e80]: test delete doesn't merge
              - generic [ref=e81]:
                - generic: test delete doesn't merge
                - button "Page menu" [ref=e82] [cursor=pointer]
            - button "Open in Right sidebar" [ref=e86] [cursor=pointer]
          - main [ref=e89]:
            - generic [ref=e91]:
              - button "Block anchor" [ref=e92] [cursor=pointer]
              - generic [ref=e93]: test block 1
            - generic [ref=e96]:
              - generic [ref=e97]:
                - button "Block toggle" [ref=e98] [cursor=pointer]
                - button "Block anchor" [ref=e99] [cursor=pointer]
                - generic [ref=e100]: test block 2
              - generic [ref=e104]:
                - button "Block anchor" [ref=e105] [cursor=pointer]
                - textbox [active] [ref=e108]
                - generic [ref=e110]: ET
              - button "Block anchor" [ref=e115] [cursor=pointer]
          - button "Unlinked References" [ref=e121] [cursor=pointer]
  - generic: shadow-cljs - Reconnecting ...
```

# Test source

```ts
  1   | import { Page } from '@playwright/test';
  2   | 
  3   | export const isMac = process.platform === "darwin";
  4   | 
  5   | export const lastBlockSelector = '.block-input-textarea >> nth=-1';
  6   | 
  7   | export const waitForRemoteIdle = async (page: Page) => {
  8   |     await page.waitForFunction(() =>
  9   |         typeof window.__ATHENS_BEHAVIOR__?.synced !== 'function'
  10  |         || window.__ATHENS_BEHAVIOR__.synced(), undefined, { timeout: 15_000 });
  11  | };
  12  | 
  13  | const waitForPersistedBlock = async (page: Page, text: string) => {
> 14  |     await page.waitForFunction(expected => {
      |                ^ TimeoutError: page.waitForFunction: Timeout 15000ms exceeded.
  15  |         const snapshot = window.__ATHENS_BEHAVIOR__?.snapshot;
  16  |         if (typeof snapshot !== 'function') {
  17  |             return true;
  18  |         }
  19  |         const contains = (node: { string?: string, children?: unknown[] }): boolean =>
  20  |             node.string === expected
  21  |             || (node.children ?? []).some(child => contains(child as typeof node));
  22  |         return snapshot('').some((pageNode: unknown) => contains(pageNode as Parameters<typeof contains>[0]));
  23  |     }, text, { timeout: 15_000 });
  24  | };
  25  | 
  26  | export const exactBlock = (page: Page, text: string) =>
  27  |     page.locator('span.block')
  28  |         .filter({ hasText: new RegExp(`^${text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}$`) })
  29  |         .first();
  30  | 
  31  | export const focusBlockEditor = async (page: Page, text: string) => {
  32  |     const editors = page.locator('textarea.block-input-textarea');
  33  |     const existingIndex = await editors.evaluateAll((elements, expected) =>
  34  |         elements.findIndex((element: HTMLTextAreaElement) => element.value === expected), text);
  35  |     if (existingIndex >= 0) {
  36  |         await editors.nth(existingIndex).click();
  37  |     } else {
  38  |         await exactBlock(page, text).click();
  39  |     }
  40  |     const focused = page.locator('.block-input-textarea:focus');
  41  |     await focused.waitFor();
  42  |     if (await focused.inputValue() !== text) {
  43  |         throw new Error(`expected to focus block ${JSON.stringify(text)}, got ${JSON.stringify(await focused.inputValue())}`);
  44  |     }
  45  |     return focused;
  46  | };
  47  | 
  48  | export const inputInLastBlock = async (page: Page, text: string) => {
  49  |     await page.click(lastBlockSelector);
  50  |     await page.fill(lastBlockSelector, text);
  51  | };
  52  | 
  53  | export const saveLastBlock = async (page: Page, text: string) => {
  54  |     await inputInLastBlock(page, text);
  55  |     // Move away from the block to force a save.
  56  |     await page.press(lastBlockSelector, 'ArrowUp');
  57  |     await waitForPersistedBlock(page, text);
  58  |     await waitForRemoteIdle(page);
  59  | };
  60  | 
  61  | export const saveLastBlockAndEnter = async (page: Page, text: string) => {
  62  |     if (text == "") {
  63  |         // This is a side effect of how we're waiting for the new block to appear below.
  64  |         // If someone finds a better way to do this you can remove this restriction.
  65  |         throw new Error("Cannot use saveLastBlockAndEnter with empty string.");
  66  |     }
  67  |     const input = page.locator(lastBlockSelector);
  68  |     await input.click();
  69  |     await input.fill(text);
  70  |     await input.evaluate((element: HTMLTextAreaElement) => {
  71  |         element.setSelectionRange(element.value.length, element.value.length);
  72  |     });
  73  |     const previousId = await input.getAttribute('id');
  74  |     await page.waitForFunction(expected => {
  75  |         const active = document.activeElement as HTMLTextAreaElement | null;
  76  |         return active?.classList.contains('block-input-textarea')
  77  |             && active.value === expected
  78  |             && active.selectionStart === expected.length
  79  |             && active.selectionEnd === expected.length;
  80  |     }, text);
  81  |     await input.press('Enter');
  82  |     await page.waitForFunction(oldId => {
  83  |         const active = document.activeElement as HTMLTextAreaElement | null;
  84  |         return active?.classList.contains('block-input-textarea')
  85  |             && active.id !== oldId
  86  |             && active.value === '';
  87  |     }, previousId);
  88  |     await waitForPersistedBlock(page, text);
  89  |     await waitForRemoteIdle(page);
  90  | };
  91  | 
  92  | export const indentLastBlock = async (page: Page) => {
  93  |     await page.click(lastBlockSelector);
  94  |     return page.press(lastBlockSelector, 'Tab');
  95  | };
  96  | 
  97  | export const unindentLastBlock = async (page: Page) => {
  98  |     await page.click(lastBlockSelector);
  99  |     return page.press(lastBlockSelector, 'Shift+Tab');
  100 | };
  101 | 
  102 | // The password-login feature (see docs/AUTH_DESIGN.md) means a fresh
  103 | // self-hosted instance shows a login/bootstrap page instead of the app
  104 | // until a session cookie exists - athens.boot dispatches
  105 | // :auth/check-session-then-boot before :remote/connect!, so without this
  106 | // the nav never appears and every spec times out on waitForBoot. This is
  107 | // test setup, not the thing under test, so it goes through the API
  108 | // (POST /auth/bootstrap on a fresh backend, or /auth/login once an
  109 | // earlier spec in the same run has already bootstrapped it - the whole
  110 | // suite shares one backend process, see playwright.config.ts's webServer)
  111 | // rather than driving the login form's UI.
  112 | const e2eCredentials = {
  113 |     email: 'e2e@athens.test',
  114 |     password: 'e2e-test-password-not-for-real-use',
```