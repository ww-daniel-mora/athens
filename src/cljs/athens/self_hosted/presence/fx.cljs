(ns athens.self-hosted.presence.fx
  (:require
    [athens.common-events :as common-events]
    [athens.self-hosted.client :as client]
    [athens.self-hosted.presence.subs :as presence.subs]
    [re-frame.core :as rf]
    [re-frame.db :as rf-db]))


(rf/reg-fx
  :presence/send-update-fx
  ;; A plain, one-off deref, not rf/subscribe - :presence/send-update-fx
  ;; fires imperatively as a re-frame effect handler, never a Reagent
  ;; render pass, so there's no reaction for subscribe to attach to. See
  ;; athens.views.blocks.textarea-keydown/textarea-key-down's own
  ;; docstring for the full reasoning (first fixed there).
  (fn [m]
    (client/send! (common-events/build-presence-update-event
                    (presence.subs/session-id-value @rf-db/app-db) m))))
