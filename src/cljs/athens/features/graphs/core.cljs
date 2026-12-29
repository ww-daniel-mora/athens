(ns athens.features.graphs.core
  "The graphs that someone is in, making one, and going from one to another. Each graph is
  a page load of its own, so nothing of one is in the browser beside another.

  A graph is a map:

  - `:uid`, `:name`, and `:color`, a keyword of `colors`.
  - `:role`: `:owner`, who can change the name and the color, or `:member`.
  - `:address`: where the browser opens it.
  - `:people`: words for who is in it, such as `Only you`.
  - `:names`: the names of everyone in it.
  - `:here?`: whether it is the one that is open.

  The color of the open graph is on the page as the CSS property `--graph-color`.

  This device keeps which graph was open last, and for each graph the uid of the page that
  was open. It keeps no titles and no names."
  (:require
    ["/components/utils/overlayHistory" :refer [leavePage]]
    [athens.features.dictation.core :as dictation]
    [athens.features.graphs.impl.device :as device]
    [athens.features.session.core   :as session]
    [athens.lib.graph-address.core  :as graph-address]
    [athens.lib.logging.core        :as log]
    [athens.lib.wire.core           :as wire]
    [athens.router                  :as router]
    [clojure.string                 :as str]
    [re-frame.core                  :as rf]))


(def colors
  "The colors that a graph can have, in the order to offer them."
  [:blue :purple :green :red :teal :brown])


(defn- here
  []
  (str (graph-address/current-root) "/"))


(defn- words-for
  [others]
  (case (count others)
    0 "Only you"
    1 (str "You and " (first others))
    (str (inc (count others)) " people")))


(defn- read-graph
  [my-uid address-here json]
  (let [{:keys [people address] :as graph} (wire/internal json)]
    (-> (select-keys graph [:uid :name :address])
        (assoc :color  (keyword (:color graph))
               :role   (keyword (:role graph))
               :people (words-for (keep #(when (not= my-uid (:uid %)) (:display-name %)) people))
               :names  (mapv :display-name people)
               :here?  (= address-here address)))))


(defn load
  "Returns the event that asks the server for the graphs of the person who is signed in.
  Without an answer, the list stays as it was."
  []
  [::load])


(rf/reg-event-fx
  ::load
  (fn [{:keys [db]} _]
    (let [my-uid (:user/uid (session/me db))]
      {:api {:path       "/graphs"
             :all?       true
             :read       #(read-graph my-uid (here) %)
             :on-success [::loaded]
             :on-failure [::load-failed]}})))


(rf/reg-fx ::remember! device/remember!)
(rf/reg-fx ::show-color! device/show-color!)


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


(rf/reg-event-fx
  ::loaded
  (fn [{:keys [db]} [_ graphs]]
    (let [here (some #(when (:here? %) %) graphs)]
      {:db           (assoc db ::all graphs)
       ::show-color! (:color here)
       ;; Whoever is not in this graph starts with the first one next time.
       ::remember!   {:last (:address here "/")}})))


(rf/reg-event-fx
  ::load-failed
  (fn [_ [_ {:keys [status]}]]
    (log/warn "The list of graphs did not come:" status)
    nil))


(rf/reg-sub ::all (fn [db _] (::all db)))
(rf/reg-sub ::form (fn [db _] (::form db)))


(defn all
  "Returns the graphs that the person who is signed in is in, the oldest first. Nil before
  the server has said. A view that calls this updates when the answer changes."
  []
  @(rf/subscribe [::all]))


(defn closed?
  "Checks whether the open address is of a graph that is not there, or that the person who
  is signed in is not in. The server does not say which. False before it has said anything.
  A view that calls this updates when the answer changes."
  []
  (let [graphs (all)]
    (and (some? graphs) (not-any? :here? graphs))))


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
      (= address (here))
      nil

      ;; The recording is in the page that would go.
      (dictation/stage db)
      {:toast (clj->js {:status      "info"
                        :title       "You are dictating"
                        :description "Finish or cancel it, then go to the other graph."})}

      :else
      {::remember! {:last address
                    :page [(here) (when (#{:page :page-by-title} (router/current-route-name-value db))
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


;; The form with a name and a color

(defn form
  "Returns what the form for a graph is about: `:new`, a graph to change or to look at, or
  nil when it is closed. A view that calls this updates when the answer changes."
  []
  (when-some [about @(rf/subscribe [::form])]
    (if (= :new about)
      :new
      (some #(when (= about (:uid %)) %) (all)))))


(rf/reg-event-db ::show-form (fn [db [_ about]] (assoc db ::form about)))


(defn show-form!
  "Opens the form for a new graph with `:new`, or for the graph with this uid. Nil closes
  it."
  [about]
  (rf/dispatch [::show-form about]))


(rf/reg-event-fx
  ::save
  (fn [{:keys [db]} [_ values]]
    (let [about (::form db)
          new?  (= :new about)
          my-uid (:user/uid (session/me db))]
      {:api {:method     (if new? :post :patch)
             :path       (if new? "/graphs" (str "/graphs/" about))
             :body       (select-keys values [:name :color])
             :read       #(read-graph my-uid (here) %)
             :on-success [(if new? ::made ::changed)]
             :on-failure [::refused]}})))


(rf/reg-event-fx
  ::made
  (fn [{:keys [db]} [_ {:keys [address] :as graph}]]
    {:db (-> db (assoc ::form nil) (update ::all (fnil conj []) graph))
     :fx [[:dispatch [::open address]]]}))


(rf/reg-event-fx
  ::changed
  (fn [{:keys [db]} [_ {:keys [uid color here?] :as graph}]]
    (cond-> {:db (-> db
                     (assoc ::form nil)
                     (update ::all (partial mapv #(if (= uid (:uid %)) graph %))))}
      here? (assoc ::show-color! color))))


(rf/reg-event-fx
  ::refused
  (fn [_ [_ {:keys [body]}]]
    {:toast (clj->js {:status      "error"
                      :title       "The graph is not saved"
                      :description (or (:detail body) "The server does not answer. Try again.")})}))


(defn save!
  "Saves the `:name` and the `:color` of the form. A new graph is made and opened, and any
  other gets them. When the server refuses, a message says why and the form stays open."
  [values]
  (rf/dispatch [::save values]))
