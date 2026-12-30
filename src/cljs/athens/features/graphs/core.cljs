(ns athens.features.graphs.core
  "The graphs that someone is in, making one, and going from one to another. Each graph is
  a page load of its own, so nothing of one is in the browser beside another.

  A graph is a map:

  - `:uid`, `:name`, and `:color`, a keyword of `colors`.
  - `:role`: `:owner`, who can change the name, the color and who is in it, or `:member`.
  - `:agents`: what your own agents may do in it, `:none`, `:read` or `:write`.
  - `:address`: where the browser opens it.
  - `:people`: words for who is in it, such as `Only you`.
  - `:everyone`: a map with `:uid`, `:name`, `:role` and `:me?` for each person in it. Its
    owner also sees `:groups`, the names of the groups that let the person in.
  - `:groups`: for its owner, the groups of single sign-on that can use it, by name. Each is
    a map with `:uid`, `:name`, and `:people`, how many people here are in it.
  - `:here?`: whether it is the one that is open.

  The color of the open graph is on the page as the CSS property `--graph-color`.

  This device keeps which graph was open last, and for each graph the uid of the page that
  was open. It keeps no titles and no names."
  (:require
    ["/components/utils/overlayHistory" :refer [leavePage]]
    [athens.features.dictation.core :as dictation]
    [athens.features.graphs.impl.device :as device]
    [athens.features.graphs.impl.known  :as known]
    [athens.lib.saving.core         :as saving]
    [athens.router                  :as router]
    [clojure.string                 :as str]
    [re-frame.core                  :as rf]))


(def colors
  "The colors that a graph can have, in the order to offer them."
  [:blue :purple :green :red :teal :brown])


(defn load
  "Returns the event that asks the server for the graphs of the person who is signed in.
  Without an answer, the list stays as it was."
  []
  [::known/load])


(rf/reg-fx
  ::go!
  (fn [address]
    ;; In a task of its own. What listens to the end of the page dispatches, which an
    ;; event cannot do, and on a phone the menu that closes first takes a step back in the
    ;; history, which would undo a page load that has begun.
    (js/setTimeout
      #(leavePage (fn [on-overlay?]
                    (if on-overlay?
                      (.replace js/location address)
                      (.assign js/location address)))))))


(rf/reg-sub ::making? (fn [db _] (::making? db)))


(defn all
  "Returns the graphs that the person who is signed in is in, the oldest first. Nil before
  the server has said. A view that calls this updates when the answer changes."
  []
  @(rf/subscribe [::known/all]))


(defn here
  "Returns the graph that is open. Nil when it is not in the list of `all`. A view that
  calls this updates when the answer changes."
  []
  (some #(when (:here? %) %) (all)))


(defn open-to-agents?
  "Checks whether the person who is signed in lets agents read the graph that is open.
  Returns false before the server has said. Takes the app state. Without it, a view that
  calls this updates when the answer changes."
  ([] @(rf/subscribe [::open-to-agents?]))
  ([db] (contains? #{:read :write} (:agents (some #(when (:here? %) %) (::known/all db))))))


(rf/reg-sub ::open-to-agents? (fn [db _] (open-to-agents? db)))


(defn closed?
  "Checks whether the open address is of a graph that is not there, or that the person who
  is signed in is not in. The server does not say which. False before it has said anything,
  and at the bare address of the server for someone who is in another graph, as the browser
  goes there. A view that calls this updates when the answer changes."
  []
  @(rf/subscribe [::known/closed?]))


(defn matching
  "Returns the graphs to offer someone who looks for `text`: those that have it in their
  name, in upper or lower case, without the one that is open. None for a blank text."
  [text]
  (if (str/blank? text)
    []
    (let [wanted (str/lower-case (str/trim text))]
      (into [] (remove #(or (:here? %) (not (str/includes? (str/lower-case (:name %)) wanted)))) (all)))))


(rf/reg-event-fx
  ::open
  (fn [{:keys [db]} [_ address]]
    (cond
      (= address (known/here))
      nil

      ;; The recording is in the page that would go.
      (dictation/stage db)
      {:toast (clj->js {:status      "info"
                        :title       "You are dictating"
                        :description "Finish or cancel it, then go to the other graph."})}

      :else
      {::known/remember! {:last address
                          :page [(known/here) (when (#{:page :page-by-title} (router/current-route-name-value db))
                                                (router/current-route-uid-compat-value db))]}
       ::go!       (device/way-back address)})))


(defn open!
  "Opens the graph at `address`, at the page that was open there last on this device. While
  someone dictates it says so instead. Changes nothing when that graph is open."
  [address]
  (rf/dispatch [::open address]))


(defn go-to-last!
  "Goes on to the graph that was open last on this device, when the browser is at the bare
  address of the server, and says whether it did. A link to a page, and an answer of a
  sign-in service, stay where they are."
  []
  (let [location     (.-location js/window)
        bare?        (= ["/" "" ""] [(.-pathname location) (.-search location) (.-hash location)])
        last-address (device/last-address)
        go?          (and bare? (some? last-address) (not= "/" last-address))]
    (when go?
      (.replace location (device/way-back last-address)))
    go?))


;; Making and changing one

(defn making?
  "Checks whether the form for a new graph is open. A view that calls this updates when the
  answer changes."
  []
  (boolean @(rf/subscribe [::making?])))


(rf/reg-event-db ::show-form (fn [db [_ open?]] (assoc db ::making? open?)))


(defn show-form!
  "Opens the form for a new graph, or closes it with false."
  [open?]
  (rf/dispatch [::show-form open?]))


(rf/reg-event-fx
  ::refused
  (fn [_ [_ {:keys [body]}]]
    {:toast (clj->js {:status      "error"
                      :title       "The graph is not saved"
                      :description (or (:detail body) "The server does not answer. Try again.")})}))


(rf/reg-event-fx
  ::make
  (fn [{:keys [db]} [_ values]]
    {:api {:method     :post
           :path       "/graphs"
           :body       values
           :read       (known/reader db)
           :on-success [::made]
           :on-failure [::refused]}}))


(rf/reg-event-fx
  ::made
  (fn [{:keys [db]} [_ {:keys [address] :as graph}]]
    {:db (-> db (assoc ::making? false) (update ::known/all (fnil conj []) graph))
     :fx [[:dispatch [::open address]]]}))


(defn make!
  "Makes a graph with this `:name` and `:color`, opens it, and closes the form. When the
  server refuses, a message says why and the form stays open."
  [values]
  (rf/dispatch [::make (select-keys values [:name :color])]))


(rf/reg-event-fx
  ::change
  (fn [{:keys [db]} [_ uid values]]
    (saving/save db {:method     :patch
                     :path       (str "/graphs/" uid)
                     :body       values
                     :read       (known/reader db)
                     :on-success [::known/changed]
                     :on-failure [::refused]})))


(defn change!
  "Gives the graph with this uid the `:name`, the `:color`, or both. What `values` leaves
  out stays. When the server refuses, a message says why and nothing changes."
  [uid values]
  (rf/dispatch [::change uid (select-keys values [:name :color])]))
