(ns athens.features.members.core
  "The accounts and invites of this Athens, as an admin sees them.

  `athens.features.members.view` draws them in Settings.

  An invite is a map. `:invite/consumed-at`, `:invite/revoked-at` and
  `:invite/expires-at` are instants in ISO 8601, with a time zone. The first two are nil
  until that happens.")


(defn invite-state
  "Returns what became of `invite`: `:consumed`, `:revoked`, `:expired` or `:pending`. It
  is `:consumed` or `:revoked` when that happened, also after it expired. It is
  `:expired` from `:invite/expires-at` on, by the clock of this computer."
  [{:invite/keys [consumed-at revoked-at expires-at]}]
  (cond
    consumed-at :consumed
    revoked-at  :revoked
    (<= (js/Date.parse expires-at) (js/Date.now)) :expired
    :else       :pending))
