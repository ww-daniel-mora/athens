(ns athens.api
  "Asks the server. All that the client gets over HTTP comes through the `:api` effect.

      {:api {:method     :patch               ; :get when left out
             :path       \"/users/u1\"
             :body       {:display-name \"Ann\"} ; or :query, or :file
             :read       #(wire/internal \"user\" %)
             :on-success [::changed]
             :on-failure [::failed]}}

  It goes to the address of the graph that is open.

  Names are those of the code, on both sides. `:read` makes what the code wants from
  one thing as the API sends it. With `:all? true` the path is that of a list: it is
  asked for until its end, and `:on-success` gets a vector of what `:read` made of
  each item.

  `:on-failure` gets `{:status :body}`. The body is the problem that the server
  tells, with a `:detail` to show, and nil when there was no answer."
  (:require
    [athens.lib.graph-address.core :as graph-address]
    [athens.lib.wire.core :as wire]
    [cljs-http.client :as http]
    [cljs.core.async :refer [go <!]]
    [re-frame.core :as rf]))


(def ^:private most-items 1000)


(defn- request
  [{:keys [method path query body file] :or {method :get}}]
  (http/request (cond-> {:method            method
                         :url               (str (graph-address/current-root) "/api/v1" path)
                         :with-credentials? true
                         ;; A form on another site cannot set this. The server
                         ;; refuses changes without it.
                         :headers           {"X-Requested-With" "XMLHttpRequest"}}
                  query (assoc :query-params (wire/public query))
                  body  (assoc :json-params (wire/public body))
                  file  (assoc :multipart-params [["file" file]]))))


(rf/reg-fx
  :api
  (fn [{:keys [query all? read on-success on-failure] :or {read wire/internal} :as ask}]
    (go
      (loop [items [] cursor nil]
        (let [{:keys [success status body]}
              (<! (request (cond-> ask
                             all? (assoc :query (cond-> (assoc query :limit most-items) cursor (assoc :cursor cursor))))))
              items (if (and success all?) (into items (map read) (:data body)) items)
              more  (when (and success all?) (:nextCursor (:meta body)))]
          (cond
            (not success) (rf/dispatch (conj on-failure {:status status :body (when (map? body) (wire/internal body))}))
            more          (recur items more)
            all?          (rf/dispatch (conj on-success items))
            :else         (rf/dispatch (conj on-success (when (map? body) (read body))))))))))
