(ns athens.features.sync.core
  "The live connection with the server. An edit shows here at once, and is sent.
  What others change comes in. The browser can have a part of the graph, and the
  connection gets what is missing (`athens.features.graph.core`).

  Edits without an answer from the server are kept on the device
  (`athens.features.kept-edits.core`), so a reload or a lost connection does not
  lose them.

  Where a function returns an event, dispatch it. A function that takes `db` takes
  the state of the app."
  (:require
    [athens.features.sync.impl.client  :as client]
    [athens.features.sync.impl.effects :as-alias effects]
    [athens.features.sync.impl.events  :as events]
    [athens.features.sync.impl.hooks   :as hooks]))


;; Connecting

(defn connect
  "Returns the event that connects to the server and gets the graph. Also sends the
  edits that were left on this device. `server` is a map with `:url`, `:http-url`
  and `:ws-url`.

  When the connection is lost, the browser tries again by itself and never gives
  up. It does give up when the server does not accept the login, when the server
  has a newer version, and when the first health check fails. `state` is then
  `:disconnected`.

  A `disconnect`, or another `connect`, before the health check is over ends this
  one."
  [server]
  [::events/connect-with-kept-edits server])


(defn disconnect
  "Returns the event that ends the connection and forgets the graph: the next
  `connect` gets all of it again. Edits without an answer stay on this device."
  []
  [::events/disconnect])


(defn state
  "Returns `:connecting`, `:connected`, `:reconnecting` or `:disconnected`. It is
  `:disconnected` before the first `connect`."
  [db]
  (events/state db))


(defn drop-connection!
  "Closes the connection as a failing network does. For tests of a lost connection."
  []
  (client/drop!))


;; Editing

(defn make-edit
  "Makes the edit `event` in the graph here, at once. Returns the effects of an event
  handler: `:db`, the state with the edit, and `:fx`, which sends it. Throws, having
  changed nothing, when the edit cannot be made.

  When the server refuses the edit, the browser takes it back and offers its text
  to copy. An edit without a connection is sent once there is one."
  [db event]
  (events/make-edit db event))


(defn saved?
  "Checks whether the server has every edit, and no event waits to be handled, which
  could make one."
  [db]
  (events/saved? db))


(defn safe-to-leave?
  "Checks whether every edit is on the server or on this device. With `only-device?`,
  checks the device only. Use that for text that was saved just now, which the server
  cannot have yet.

  An event that waits to be handled could make an edit. While one waits, the check of
  the device says no. The check of the server does not look at such events, so without
  `only-device?` the answer is yes when the server has every edit."
  [db only-device?]
  (events/safe-to-leave? db only-device?))


(defn late-save
  "Returns the event for text that an editor saved to the block `uid`, which is not in
  the graph. It does something only for the block that was being edited when someone
  else took it away, and only once. If that person moved the block, the text is saved
  where it is now. If they deleted it, or it cannot be loaded, a message offers the
  text to copy. Text that is blank, or that the block had already, is dropped."
  [uid string]
  [::events/block-gone {:uid uid :string string}])


;; Logging out

(defn log-out
  "Returns the event that dispatches the event `then` when the user may log out. When
  edits would be lost, the browser asks first and says how many. It counts those
  that other tabs left on this device too.

  Dispatch this before you ask the server to end the session. Once the session has
  ended, dispatch `logged-out`."
  [then]
  [::events/ask-to-lose-edits then])


(defn logged-out
  "Returns the event that takes the edits of the user `user-uid` off this device, and
  then ends the connection like `disconnect`. With nil for `user-uid`, it leaves the
  edits on the device. `safe-to-leave?` does not wait for edits without an answer
  after it.

  Dispatch this after the session has ended, when `log-out` has let the user go.
  Dispatch `disconnect` to keep the edits on the device."
  [user-uid]
  [::events/logged-out user-uid])


;; What is not about the graph

(defn tell!
  "Sends the server a message that is not about the graph. It is lost when there is
  no connection."
  [message]
  (client/send! message)
  nil)


(defn on-message!
  "Calls `f` with the arguments of each message of the server of this `type`, such as
  `:presence/online`, that is not about the graph. `f` returns the events to
  dispatch. One function hears a type: this one replaces the one before. Returns
  nothing."
  [type f]
  (hooks/on-message! type f))


(defn on-change!
  "Calls `f` with data about something that happened. `f` returns the events to
  dispatch, at that moment. `what` is one of:

  - `:connected`: the server has what it needs, and takes edits. No data.
  - `:lost`: the connection is lost. No data.
  - `:disconnected`: `disconnect` or `logged-out` ended the connection. No data.
  - `:graph-received`: the pages of the graph came. No data.
  - `:page-gone`: someone else deleted the page on the screen, or merged it into
    another. `:title` is its title.
  - `:login-invalid`: the server does not accept the login. No data.
  - `:unreachable`: the health check before connecting failed, so there is no graph.
    `:then` is the event to dispatch if the login is still good.

  One function hears each `what`: this one replaces the one before. Returns nothing."
  [what f]
  (hooks/on-change! what f))
