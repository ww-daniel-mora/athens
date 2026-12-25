# Current js-joda browser locale architecture

Athens uses `@js-joda/core` 6.1.0, `@js-joda/timezone` 2.25.2, `@js-joda/locale` 5.2.0, `@js-joda/locale_en-us` 5.2.0, and `cldrjs` 0.5.5. `athens.lib.dates.core` must not use `tick.locale-en-us`: 5.x split `Locale` into `@js-joda/locale` and made locale_en-us a side-effect data package. Import both directly and pass `Locale.US` explicitly to tick formatters; use `java.util.Locale/US` on the JVM.

The prebuilt locale bundle contains US data but retains guarded `require("cldr-data")` calls. Shadow statically resolves them before runtime try/catch, so both `:app` and `:karma-test` map `cldr-data` to `src/js/cldrDataUnavailable.js`, a throwing function. The bundle catches it and uses bundled data; do not install the enormous full `cldr-data` package unless the application actually needs arbitrary locales.

`npm run client:test` now uses `scripts/karma-playwright-runner.mjs`: Karma keeps its CLJS adapter/reporters while Playwright Chromium performs capture. This replaces `karma-chrome-launcher`, which opened Chrome but never completed capture on this host. Verified 156/156 CLJS tests, cold 4,089-file app build, three clean isolated-backend boots, targeted daily-note title e2e, and clean outdated checks.

See `mem:modernization/js-joda-cljc-java-time-pairing` for the earlier cross-ecosystem version-drift failure.