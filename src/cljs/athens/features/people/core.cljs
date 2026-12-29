(ns athens.features.people.core
  "People and their names.

  The name of a person is the name of their account. A person has a page, titled
  `@` and the name, such as `@Ada`.

  `me` and `everyone` have two forms. Call them without an argument in a view,
  which updates when the answer changes. Give them the app state in other code,
  such as an event handler."
  (:require
    [athens.events.users   :as users]
    [athens.features.session.core :as session]
    [athens.lib.links.core :as links]
    [clojure.string        :as str]
    [re-frame.core         :as rf]))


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
   (names (users/directory-value db))))


(rf/reg-sub
  ::me
  (fn [db _]
    (me db)))


(rf/reg-sub
  ::everyone
  :<- [:users/directory]
  (fn [directory _]
    (names directory)))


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
