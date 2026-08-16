(ns athens.views.pages.page-test
  (:require
    [athens.db                    :as db]
    [athens.views.pages.page      :as page]
    [clojure.test                 :refer [deftest is]]
    [datascript.core              :as d]))


(deftest reactive-page-eid-by-title-reflects-a-page-created-after-first-checked-test
  ;; page-by-title used to resolve its "does this page exist" check with a
  ;; raw, one-time @db/dsdb deref (common-db/e-by-av) - correct at the
  ;; instant it ran, but never re-checked. Confirmed live against a real
  ;; self-hosted instance: a page whose data was still arriving over the
  ;; websocket (e.g. right after a fresh boot) got stuck showing
  ;; "404: Page not found" forever, even once the real data landed a moment
  ;; later - nothing ever prompted a re-check. reactive-page-eid-by-title
  ;; fixes this by going through athens.reactive/pull, the same
  ;; tx-report-count-driven reactive layer every other page-existence check
  ;; in this app already uses (see get-reactive-block-or-page-by-uid) -
  ;; transacting into the real db/dsdb (not a fresh with-redefs conn -
  ;; athens.reactive's tx listener is wired to this specific conn instance
  ;; at namespace load time) must be reflected by the very next call, with
  ;; no remount or re-subscribe needed.
  (let [title (str "reactive-page-eid-by-title-test-" (random-uuid))]
    (is (nil? (page/reactive-page-eid-by-title title))
        "no page with this title exists yet")
    (d/transact! db/dsdb [{:node/title title :block/uid (str (random-uuid))}])
    (is (int? (page/reactive-page-eid-by-title title))
        "the very next call reflects the page that was just transacted in - a raw one-time deref captured before this transact would never have seen it")))
