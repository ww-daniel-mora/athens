(ns athens.common-events.graph.schema
  (:require
    [malli.core  :as m]
    [malli.error :as me]
    [malli.util  :as mu]))


(def atomic-op-types
  [:enum
   :block/new    ; ✓
   :block/save   ; ✓
   :block/open   ; ✓
   :block/remove ; ✓
   :block/move   ; ✓
   :page/new     ; ✓
   :page/rename  ; ✓
   :page/merge   ; ✓
   :page/remove  ; ✓
   :shortcut/new
   :shortcut/remove
   :shortcut/move
   :user/invite
   :user/complete-invite
   :user/update-role
   :user/revoke
   :api-token/create
   :api-token/revoke])


;; Identity

(def block-id [:block/uid string?])

(def page-id [:page/title string?])


;; Block

(def child-position
  [:or
   [:map
    page-id
    [:relation [:enum
                :first
                :last]]]
   [:map
    block-id
    [:relation [:enum
                :first
                :last]]]])


(def sibling-position
  [:map
   block-id
   [:relation [:enum
               :before
               :after]]])


(def property-position
  [:or
   [:map
    block-id
    [:relation [:map page-id]]]
   [:map
    page-id
    [:relation [:map page-id]]]])


(def block-position
  [:or
   child-position
   sibling-position
   property-position])


(def op-block-new
  [:map
   [:op/args
    [:map
     block-id
     [:block/position block-position]]]])


(def op-block-save
  [:map
   [:op/args
    [:map
     block-id
     [:block/string string?]]]])


(def op-block-open
  [:map
   [:op/args
    [:map
     block-id
     [:block/open? boolean?]]]])


(def op-block-remove
  [:map
   [:op/args
    [:map
     block-id]]])


(def op-block-move
  [:map
   [:op/args
    [:map
     block-id
     [:block/position block-position]]]])


;; Page

(def op-page-new
  [:map
   [:op/args
    [:map
     page-id]]])


(def op-page-rename
  [:map
   [:op/args
    [:map
     page-id
     [:target
      [:map
       page-id]]]]])


(def op-page-merge
  [:map
   [:op/args
    [:map
     page-id
     [:target
      [:map
       page-id]]]]])


(def op-page-remove
  [:map
   [:op/args
    [:map
     page-id]]])


;; Shortcut

(def shortcut-position
  [:map
   page-id
   [:relation [:enum
               :before
               :after]]])


(def op-shortcut-new
  [:map
   [:op/args
    [:map
     page-id]]])


(def op-shortcut-remove
  [:map
   [:op/args
    [:map
     page-id]]])


(def op-shortcut-move
  [:map
   [:op/args
    [:map
     page-id
     [:shortcut/position shortcut-position]]]])


;; User

(def user-id [:user/uid string?])

(def op-user-invite
  [:map
   [:op/args
    [:map
     ;; Optional only for replay compatibility with events written before
     ;; user IDs and invite tokens moved into the event payload. New event
     ;; builders always provide both so every replica resolves identically.
     [:user/uid {:optional true} string?]
     [:user/email string?]
     [:user/role [:enum :admin :member]]
     [:user/invite-token {:optional true} string?]
     ;; nil for the very first (bootstrap) admin account, which has no
     ;; inviter - every other invite is created by an existing user.
     [:user/invited-by {:optional true} [:maybe string?]]]]])

(def op-user-complete-invite
  [:map
   [:op/args
    [:map
     [:user/invite-token string?]
     [:user/auth-method [:enum :password :oidc]]
     [:user/display-name string?]
     [:user/password-hash {:optional true} string?]
     [:user/oidc-issuer {:optional true} string?]
     [:user/oidc-subject {:optional true} string?]]]])

(def op-user-update-role
  [:map
   [:op/args
    [:map
     user-id
     [:user/role [:enum :admin :member]]]]])

(def op-user-revoke
  [:map
   [:op/args
    [:map
     user-id]]])


;; API tokens

(def api-token-id [:api-token/uid string?])

(def op-api-token-create
  [:map
   [:op/args
    [:map
     api-token-id
     [:api-token/user string?]
     [:api-token/hash string?]
     [:api-token/prefix string?]
     [:api-token/display-name [:maybe string?]]]]])

(def op-api-token-revoke
  [:map
   [:op/args
    [:map
     api-token-id]]])


;; Registry

(def op-type-atomic-common
  [:map
   [:op/type atomic-op-types]
   [:op/atomic? true?]])


(def with-common
  (partial mu/merge op-type-atomic-common))


(def atomic-op
  [:schema
   {:registry
    {::atomic-op    [:multi {:dispatch :op/type}
                     [:block/new       (with-common op-block-new)]
                     [:block/save      (with-common op-block-save)]
                     [:block/open      (with-common op-block-open)]
                     [:block/remove    (with-common op-block-remove)]
                     [:block/move      (with-common op-block-move)]
                     [:page/new        (with-common op-page-new)]
                     [:page/rename     (with-common op-page-rename)]
                     [:page/merge      (with-common op-page-merge)]
                     [:page/remove     (with-common op-page-remove)]
                     [:shortcut/new    (with-common op-shortcut-new)]
                     [:shortcut/remove (with-common op-shortcut-remove)]
                     [:shortcut/move   (with-common op-shortcut-move)]
                     [:user/invite          (with-common op-user-invite)]
                     [:user/complete-invite (with-common op-user-complete-invite)]
                     [:user/update-role     (with-common op-user-update-role)]
                     [:user/revoke          (with-common op-user-revoke)]
                     [:api-token/create     (with-common op-api-token-create)]
                     [:api-token/revoke     (with-common op-api-token-revoke)]
                     [:composite/consequence [:ref ::composite-op]]]
     ::composite-op [:map
                     [:op/type [:enum :composite/consequence]]
                     [:op/atomic? false?]
                     [:op/trigger map?]
                     [:op/consequences [:sequential [:ref ::atomic-op]]]]}}
   ::atomic-op])


(def valid-atomic-op?
  (m/validator atomic-op))


(defn explain-atomic-op
  [data]
  (-> atomic-op
      (m/explain data)
      (me/humanize)))
