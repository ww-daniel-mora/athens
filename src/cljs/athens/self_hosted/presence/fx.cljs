(ns athens.self-hosted.presence.fx
  (:require
    [athens.common-events :as common-events]
    [athens.features.sync.core :as sync]
    [athens.lib.logging.core :as log]
    [athens.self-hosted.presence.subs :as presence.subs]
    [re-frame.core :as rf]
    [re-frame.db :as rf-db]))


;; What the server says about who is online.
(sync/on-message! :presence/session-id
                  (fn [{:keys [session-id]}]
                    (log/info "Session id:" (pr-str session-id))
                    [[:presence/add-session-id session-id]]))


(sync/on-message! :presence/online
                  (fn [{:keys [username] :as user}]
                    (log/info "User online:" (pr-str username))
                    [[:presence/add-user user]]))


(sync/on-message! :presence/all-online
                  (fn [users]
                    [[:presence/all-online users]]))


(sync/on-message! :presence/offline
                  (fn [{:keys [username] :as user}]
                    (log/info "User offine:" (pr-str username))
                    [[:presence/remove-user user]]))


(sync/on-message! :presence/update
                  (fn [session]
                    (log/debug "User update:" (pr-str session))
                    [[:presence/update session]]))


;; Without a connection we do not know who is online.
(sync/on-change! :lost (constantly [[:presence/clear]]))
(sync/on-change! :disconnected (constantly [[:presence/clear]]))


(rf/reg-fx
  :presence/send-update-fx
  ;; A plain, one-off deref, not rf/subscribe - :presence/send-update-fx
  ;; fires imperatively as a re-frame effect handler, never a Reagent
  ;; render pass, so there's no reaction for subscribe to attach to. See
  ;; athens.views.blocks.textarea-keydown/textarea-key-down's own
  ;; docstring for the full reasoning (first fixed there).
  (fn [m]
    (sync/tell! (common-events/build-presence-update-event
                  (presence.subs/session-id-value @rf-db/app-db) m))))
