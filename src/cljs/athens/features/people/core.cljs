(ns athens.features.people.core
  "People, their names and their photos.

  The name of a person is the name of their account. A person has a page, titled
  `@` and the name, such as `@Ada`.

  `me`, `everyone`, `name-of` and `photos` have two forms. Call them without an argument in a view,
  which updates when the answer changes. Give them the app state in other code,
  such as an event handler."
  (:refer-clojure :exclude [load])
  (:require
    [athens.features.people.impl.events :as events]
    [athens.features.session.core       :as session]
    [athens.lib.graph-address.core      :as graph-address]
    [athens.lib.links.core              :as links]
    [clojure.string                     :as str]
    [re-frame.core                      :as rf]))


(defn load
  "Returns the event that asks the server for the active accounts. Without an answer, the
  list stays as it was. The server also sends the list by itself when someone joins or gets
  another name. When that is you, `me` follows."
  []
  [::events/load])


(defn me
  "Returns the name of the person who is signed in, or nil when nobody is."
  ([]
   @(rf/subscribe [::me]))
  ([db]
   (:user/display-name (session/me db))))


(defn- names
  [directory]
  (mapv :user/display-name directory))


(defn everyone
  "Returns the names of all active accounts, as the server last sent them and in
  its order. The vector is empty before the browser has the list."
  ([]
   @(rf/subscribe [::everyone]))
  ([db]
   (names (events/directory db))))


(rf/reg-sub
  ::me
  (fn [db _]
    (me db)))


(rf/reg-sub
  ::everyone
  :<- [::events/directory]
  (fn [directory _]
    (names directory)))


(defn- photo-addresses
  [directory]
  (into {}
        (for [[person [{:user/keys [uid photo]} & others]] (group-by :user/display-name directory)
              :when (and photo (empty? others))]
          [person (str (graph-address/current-root) "/api/v1/users/" (js/encodeURIComponent uid) "/photos/" photo)])))


(defn name-of
  "Returns the name of the active account with this `:user/uid`, or nil when the list has
  none."
  ([user-uid]
   @(rf/subscribe [::name-of user-uid]))
  ([db user-uid]
   (some #(when (= user-uid (:user/uid %)) (:user/display-name %))
         (events/directory db))))


(rf/reg-sub
  ::name-of
  (fn [db [_ user-uid]]
    (name-of db user-uid)))


(defn photos
  "Returns a map from the name of a person to the address of their photo. It has only the
  active accounts with a photo. A name that two accounts have is left out, as nothing tells
  whose photo it would be."
  ([]
   @(rf/subscribe [::photos]))
  ([db]
   (photo-addresses (events/directory db))))


(rf/reg-sub
  ::photos
  :<- [::events/directory]
  (fn [directory _]
    (photo-addresses directory)))


(defn page
  "Returns the title of the page of the person called `person`, such as `@Ada`.
  For nil it returns `@`."
  [person]
  (str "@" person))


(defn link
  "Returns the link to the page of the person called `person`, such as
  `[[@Ada]]`. For nil it returns `[[@]]`."
  [person]
  (links/page-link (page person)))


(defn name-in
  "Returns the name of the person, when the text is one link to the page of a
  person, such as `Ada` for `[[@Ada]]`. Returns nil for any other text, also when
  there is white space around the link or no name after the `@`, and for nil."
  [text]
  (let [title (links/title-or-text text)]
    (when (and (not= title text) (str/starts-with? title "@"))
      (not-empty (subs title 1)))))


(defn mentioned
  "Returns the names of the people that a text names. A text names a person where it
  has the link to their page, such as `[[@Ada]]`, anywhere in it. `db` is the app
  state, which has the accounts. Leaves out `except`, such as the author of the
  text. The names are in the order of `everyone`, one for each account. Returns an
  empty vector when the text names nobody."
  [db text except]
  (filterv #(and (str/includes? text (link %))
                 (not= % except))
           (everyone db)))
