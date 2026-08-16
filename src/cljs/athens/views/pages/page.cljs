(ns athens.views.pages.page
  (:require
    ["/components/Page/Page"      :refer [PageNotFound]]
    [athens.db                    :as    db]
    [athens.reactive              :as    reactive]
    [athens.router                :as    router]
    [athens.views.blocks.core     :as    blocks]
    [athens.views.pages.node-page :as    node-page]
    [re-frame.core                :as    rf]))


(defn reactive-page-eid-by-title
  "Reactive lookup for page-by-title below - a page's title is its only
  unique identifying attribute, so [:node/title title] is a valid
  DataScript lookup ref. Returns nil (not an exception) when no page with
  this title exists yet - see athens.reactive/pull's own docstring for why
  that's safe.

  Replaces a raw, one-time common-db/e-by-av @db/dsdb deref - correct at
  the instant it ran, but never re-checked. Confirmed live against a real
  self-hosted instance: a page whose data was still arriving over the
  websocket (e.g. right after a fresh boot/reload) got stuck showing
  \"404: Page not found\" forever, even once the real data landed a moment
  later - nothing ever prompted a re-check. Going through
  athens.reactive/pull instead - the same tx-report-count-driven reactive
  layer every other page-existence check in this app already uses (see
  get-reactive-block-or-page-by-uid below) - means any component deref'ing
  this is automatically re-rendered the moment the page's data actually
  lands, not just at first mount."
  [title]
  (:db/id @(reactive/pull db/dsdb '[:db/id] [:node/title title])))


(defn page-by-title
  []
  (let [title    (rf/subscribe [:current-route/page-title])
        page-eid (reactive-page-eid-by-title @title)]
    (if (int? page-eid)
      [node-page/page page-eid {:pt "1.75rem"}]
      [:> PageNotFound {:title @title
                        :onClickHome #(router/navigate :pages)}])))


(defn page
  "Can be a block or a node page."
  []
  (let [uid (rf/subscribe [:current-route/uid])
        {:keys [node/title block/string db/id]} (reactive/get-reactive-block-or-page-by-uid @uid)]
    (cond
      title [node-page/page id {:pt "1.75rem"}]
      string [blocks/page id]
      :else [:> PageNotFound {:onClickHome #(router/navigate :pages)}])))
