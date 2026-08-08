(ns athens.common-events.graph.atomic
  "⚛️ Atomic Graph Ops.

  4 groups of Graph Ops:
  * block
  * page
  * shortcut
  * user"
  (:require
    [athens.common.utils :as utils]))


;; Block Ops

(defn make-block-new-op
  "Creates `:block/new` atomic op.
   - `block-uid` - `:block/uid` of new block to be created
   - `position` - new blocks position
      - for siblings: `:before` or `:after` together with `ref-uid`
      - for children: `:first`, `:last` together with `:block/uid` or `:page/title`"
  [block-uid position]
  {:op/type    :block/new
   :op/atomic? true
   :op/args    {:block/uid      block-uid
                :block/position position}})


(defn make-block-save-op
  "Creates `:block/save` atomic op.
   - `block-uid` - `:block/uid` of block to be saved
   - `string` - new value of `:block/string` to be saved"
  [block-uid string]
  {:op/type    :block/save
   :op/atomic? true
   :op/args    {:block/uid    block-uid
                :block/string string}})


(defn make-block-open-op
  "Creates `:block/open` atomic op.
   - `block-uid` - `:block/uid` of block to be opened/closed
   - `open?` - should we open or close the block"
  [block-uid open?]
  {:op/type    :block/open
   :op/atomic? true
   :op/args    {:block/uid   block-uid
                :block/open? open?}})


(defn make-block-remove-op
  "Creates `:block/remove` atomic op.
   - `block-uid` - `:block/uid` of block to be removed"
  [block-uid]
  {:op/type    :block/remove
   :op/atomic? true
   :op/args    {:block/uid block-uid}})


(defn make-block-move-op
  "Creates `:block/move` atomic op.
   - `block-uid` - `:block/uid` of block to move
  - `position` - new blocks position
      - for siblings: `:before` or `:after` together with `ref-uid`
      - for children: `:first`, `:last` together with `:block/uid` or `:page/title`"
  [block-uid position]
  {:op/type    :block/move
   :op/atomic? true
   :op/args    {:block/uid      block-uid
                :block/position position}})


;; Page Ops

(defn make-page-new-op
  "Creates `:page/new` atomic op.
   - `title` - Page title to be created "
  [title]
  {:op/type    :page/new
   :op/atomic? true
   :op/args    {:page/title title}})


(defn make-page-rename-op
  "Creates `:page/rename` atomic op.
   - `title` - Page title before rename,
   - `new-title` - Page should have this title after operation"
  [title new-title]
  {:op/type    :page/rename
   :op/atomic? true
   :op/args    {:page/title title
                :target     {:page/title new-title}}})


(defn make-page-merge-op
  "Creates `:page/merge` atomic op.
   - `title` - title of page to be merged into `to-title`
   - `to-title` - title merge to this page"
  [title to-title]
  {:op/type    :page/merge
   :op/atomic? true
   :op/args    {:page/title title
                :target     {:page/title to-title}}})


(defn make-page-remove-op
  "Creates `:page/remove` atomic op.
   - `title` - title of page to be deleted"
  [title]
  {:op/type    :page/remove
   :op/atomic? true
   :op/args    {:page/title title}})


;; Shortcut

(defn make-shortcut-new-op
  "Creates `:shortcut/new` atomic op.
   - `title` - title of page to be added to shortcuts"
  [title]
  {:op/type    :shortcut/new
   :op/atomic? true
   :op/args    {:page/title title}})


(defn make-shortcut-remove-op
  "Creates `:shortcut/remove` atomic op.
   - `title` - title of page to be removed from shortcuts"
  [title]
  {:op/type    :shortcut/remove
   :op/atomic? true
   :op/args    {:page/title title}})


(defn make-shortcut-move-op
  "Creates `:shortcut/move` atomic op.
   - `title` - title of page to be moved to new position in shortcuts
   - `position` - new position for shortcut
      - `:page/title` - title of page relative to which source page is to be moved
      - `relation` - move the source-name :above or :below title"
  [title position]
  {:op/type    :shortcut/move
   :op/atomic? true
   :op/args    {:page/title        title
                :shortcut/position position}})


;; User Ops

(defn make-user-invite-op
  "Creates `:user/invite` atomic op.
   - `email` - email of the person being invited
   - `role` - `:admin` or `:member`
   - `invited-by` - `:user/uid` of the user creating the invite, or `nil`
     for the very first (bootstrap) admin account, which has no inviter"
  [email role invited-by]
  {:op/type    :user/invite
   :op/atomic? true
   :op/args    {:user/uid          (utils/gen-block-uid)
                :user/email        email
                :user/role         role
                :user/invite-token (utils/gen-invite-token)
                :user/invited-by   invited-by}})


(defn make-user-complete-invite-password-op
  "Creates `:user/complete-invite` atomic op for the password auth method,
   consuming an invite token to activate the invited account.
   - `invite-token` - the token from the invite link
   - `display-name` - the name to show for this user
   - `password-hash` - the already-hashed password (never the raw password)"
  [invite-token display-name password-hash]
  {:op/type    :user/complete-invite
   :op/atomic? true
   :op/args    {:user/invite-token  invite-token
                :user/auth-method   :password
                :user/display-name  display-name
                :user/password-hash password-hash}})


(defn make-user-complete-invite-oidc-op
  "Creates `:user/complete-invite` atomic op for the OIDC auth method,
   consuming an invite token to activate the invited account.
   - `invite-token` - the token from the invite link
   - `display-name` - the name to show for this user
   - `oidc-issuer` - the IdP's issuer URL
   - `oidc-subject` - the IdP's `sub` claim for this user"
  [invite-token display-name oidc-issuer oidc-subject]
  {:op/type    :user/complete-invite
   :op/atomic? true
   :op/args    {:user/invite-token invite-token
                :user/auth-method  :oidc
                :user/display-name display-name
                :user/oidc-issuer  oidc-issuer
                :user/oidc-subject oidc-subject}})


(defn make-user-update-role-op
  "Creates `:user/update-role` atomic op.
   - `uid` - `:user/uid` of the user to update
   - `role` - new `:admin` or `:member` role"
  [uid role]
  {:op/type    :user/update-role
   :op/atomic? true
   :op/args    {:user/uid  uid
                :user/role role}})


(defn make-user-revoke-op
  "Creates `:user/revoke` atomic op.
   - `uid` - `:user/uid` of the user to revoke"
  [uid]
  {:op/type    :user/revoke
   :op/atomic? true
   :op/args    {:user/uid uid}})


(defn make-api-token-create-op
  "Creates `:api-token/create` atomic op. `token-hash` must already be
   hashed (see athens.self-hosted.auth) - the raw token value is never
   part of any op, never durably logged.
   - `token-uid` - a fresh, server-generated id for this token entity
   - `user-uid` - `:user/uid` of the account this token authenticates as
   - `token-hash` - the salted-SHA-256 hash of the raw token
   - `token-prefix` - the short, non-secret prefix shown in listings
   - `display-name` - an optional user-given label for this token"
  [token-uid user-uid token-hash token-prefix display-name]
  {:op/type    :api-token/create
   :op/atomic? true
   :op/args    {:api-token/uid          token-uid
                :api-token/user         user-uid
                :api-token/hash         token-hash
                :api-token/prefix       token-prefix
                :api-token/display-name display-name}})


(defn make-api-token-revoke-op
  "Creates `:api-token/revoke` atomic op.
   - `token-uid` - `:api-token/uid` of the token to revoke"
  [token-uid]
  {:op/type    :api-token/revoke
   :op/atomic? true
   :op/args    {:api-token/uid token-uid}})
