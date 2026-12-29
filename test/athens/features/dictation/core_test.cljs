(ns athens.features.dictation.core-test
  "What dictation promises. The browser's microphone and the server are played by
  this file, one step at a time."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.features.dictation.core       :as dictation]
    [athens.features.graph.core           :as graph]
    [athens.features.link-offers.core     :as link-offers]
    [athens.features.records.core         :as records]
    [athens.features.session.core         :as session]
    [athens.lib.dates.core                :as dates]
    [athens.lib.editor-elements.core      :as editor-elements]
    [athens.lib.embeds.core               :as embeds]
    [athens.util                          :as util]
    [cljs.test                            :refer-macros [async deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [day8.re-frame.test                   :refer-macros [run-test-sync]]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]
    [reagent.core                         :as r]))


;; Uids like the app's own.
(def ^:private note "a1f3c9e20")
(def ^:private gone "f9e8d7c6b")


;; The world outside: `:answer!` lets the browser give the microphone or refuse it,
;; `:recorders` and `:tracks` are what it made, `:asked` what the server was asked,
;; `:offered` and `:told` what the user was shown.
(def ^:private world (atom nil))
(def ^:private before-test (atom nil))


(defn- edit-graph!
  [op]
  (atomic-resolver/resolve-transact! db/dsdb (common-events/build-atomic-event op)))


(defn- text-of
  [uid]
  (common-db/get-block-string @db/dsdb uid))


(defn- set-global!
  [object property value]
  (js/Object.defineProperty object property #js {:value value :configurable true :writable true}))


(defn- fake-recorder
  "Like MediaRecorder: a stopped one gives what it has, and then says so."
  [_stream options]
  (this-as this
           (set! (.-state this) "inactive")
           (set! (.-mimeType this) (.-mimeType options))
           (set! (.-start this) #(set! (.-state this) "recording"))
           (set! (.-stop this) (fn []
                                 (set! (.-state this) "inactive")
                                 (.ondataavailable this #js {:data (js/Blob. #js ["sound"])})
                                 (.onstop this)))
           (swap! world update :recorders conj this)
           this))


(defn- allow!
  "The browser gives the microphone."
  []
  (let [track #js {:live true}]
    (set! (.-stop track) #(set! (.-live track) false))
    (swap! world update :tracks conj track)
    ((:yes @world) #js {:getTracks (fn [] #js [track])})))


(defn- refuse!
  [error-name]
  ((:no @world) #js {:name error-name}))


(defn- microphone-on?
  []
  (boolean (some #(.-live %) (:tracks @world))))


(defn- answer!
  "The server answers the newest question."
  [kind answer]
  (rf/dispatch (conj (kind (peek (:asked @world))) answer)))


(defn- start!
  "Someone presses the button with the cursor in the block `uid`, after the text
  `before`. The focus is then back where it was."
  [uid before]
  (let [focused  js/document.activeElement
        textarea (js/document.createElement "textarea")]
    (set! (.-id textarea) (editor-elements/editor-id uid))
    (set! (.-className textarea) editor-elements/block-editor-class)
    (set! (.-value textarea) before)
    (.appendChild js/document.body textarea)
    (.focus textarea)
    (.setSelectionRange textarea (count before) (count before))
    (dictation/press!)
    (.remove textarea)
    (.focus focused)))


(defn- hear!
  "A whole dictation for `uid`, in which someone says `text`."
  [uid before text]
  (start! uid before)
  (allow!)
  (dictation/stop!)
  (answer! :on-success {:text text}))


(use-fixtures :each
  {:before (fn []
             (reset! before-test {:graph    @db/dsdb
                                  :devices  (js/Object.getOwnPropertyDescriptor js/navigator "mediaDevices")
                                  :recorder js/MediaRecorder
                                  :toast    util/toast})
             (reset! world {:recorders [] :tracks [] :asked [] :offered [] :told []})
             (set-global! js/navigator "mediaDevices"
                          #js {:getUserMedia (fn [_]
                                               #js {:then (fn [yes no] (swap! world assoc :yes yes :no no))})})
             (set! (.-isTypeSupported fake-recorder) #(= "audio/mp4" %))
             (set-global! js/globalThis "MediaRecorder" fake-recorder)
             ;; The message that offers a text.
             (set! util/toast #(swap! world update :offered conj (.-description %)))
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (edit-graph! (atomic-ops/make-page-new-op "Notes"))
             (edit-graph! (atomic-ops/make-block-new-op note {:page/title "Notes" :relation :last}))
             (edit-graph! (graph-ops/build-block-save-op @db/dsdb note "Call Ann today.")))
   :after  (fn []
             (let [{:keys [graph devices recorder toast]} @before-test]
               (set! util/toast toast)
               (if devices
                 (js/Object.defineProperty js/navigator "mediaDevices" devices)
                 (js-delete js/navigator "mediaDevices"))
               (set-global! js/globalThis "MediaRecorder" recorder)
               (d/reset-conn! db/dsdb graph)))})


(defn- outside!
  "Stands in for the server, the messages and the graph's way to the server. Call it
  inside `run-test-sync`, which takes this back."
  []
  (reset! rf-db/app-db {:something "else"})
  (rf/reg-fx :api #(swap! world update :asked conj %))
  (rf/reg-fx :toast #(swap! world update :told conj (.-title %)))
  (rf/reg-event-fx :block/save
                   (fn [_ [_ {:keys [uid string]}]]
                     (edit-graph! (graph-ops/build-block-save-op @db/dsdb uid string))
                     nil)))


(defn- with-editor
  "Runs `f` with an editor of the block `uid` on the page that holds `text`."
  [uid text f]
  (let [textarea (js/document.createElement "textarea")
        gone!    (editor-elements/register! (editor-elements/editor-id uid) textarea)]
    (.appendChild js/document.body textarea)
    (set! (.-value textarea) text)
    (try
      (f textarea)
      (finally
        (gone!)
        (.remove textarea)))))


(defn- soon
  "A promise for when the events that are under way are handled."
  []
  (js/Promise. #(js/setTimeout % 50)))


(deftest whether-the-user-can-dictate
  (testing "yes, with a speech service and a browser that records"
    (is (true? (dictation/enabled? (session/signed-in {} {:transcription-enabled true})))))
  (testing "no, without a speech service"
    (is (false? (dictation/enabled? {})))
    (is (false? (dictation/enabled? (session/signed-in {} {:transcription-enabled false})))))
  (testing "no, on a page that gets no microphone"
    (set-global! js/navigator "mediaDevices" js/undefined)
    (is (false? (dictation/enabled? (session/signed-in {} {:transcription-enabled true}))))))


(deftest the-stages
  (run-test-sync
    (outside!)
    (let [now      js/Date.now
          answers  (atom [])
          follower (r/track! #(swap! answers conj (:stage (dictation/current))))
          stages   #(do (r/flush) @answers)]
      (set! js/Date.now (constantly 1700000000000))
      (testing "none before the first dictation"
        (is (nil? (dictation/current)))
        (is (nil? (dictation/stage {}))))
      (testing "asking, until the browser gives the microphone"
        (start! note "")
        (is (= {:stage :asking :place "In Notes" :longest 300000} (dictation/current)))
        (is (= :asking (dictation/stage @rf-db/app-db)))
        (is (= [nil :asking] (stages))))
      (testing "listening, since a known time"
        (allow!)
        (is (= {:stage :listening :place "In Notes" :longest 300000 :started-at 1700000000000} (dictation/current)))
        (is (microphone-on?))
        (is (= [nil :asking :listening] (stages))))
      (testing "writing, once it is stopped, with the microphone off"
        (dictation/stop!)
        (is (= :writing (:stage (dictation/current))))
        (is (not (microphone-on?)))
        (is (= [["/transcriptions" :post "audio/mp4" 5]]
               (map (fn [{:keys [path method file]}] [path method (.-type file) (.-size file)]) (:asked @world)))))
      (testing "failed, with what the server said"
        (answer! :on-failure {:status 503 :body {:detail "Too busy."}})
        (is (= {:stage :failed :place "In Notes" :longest 300000 :started-at 1700000000000 :problem "Too busy."} (dictation/current))))
      (testing "none, once the text is in the block, and the rest of the app state is as it was"
        (dictation/retry!)
        (stages)
        (answer! :on-success {:text "Hello."})
        (is (nil? (dictation/current)))
        ;; No page to link to.
        (answer! :on-success {:mentions []})
        (is (= {:something "else"} @rf-db/app-db))
        (is (= [nil :asking :listening :writing :failed :writing nil] (stages))))
      (r/dispose! follower)
      (set! js/Date.now now))))


(deftest a-failure
  (run-test-sync
    (outside!)
    (start! note "")
    (allow!)
    (dictation/stop!)
    (testing "says so when there is no answer at all"
      (answer! :on-failure {:status 0 :body nil})
      (is (= "The server did not answer." (:problem (dictation/current)))))
    (testing "sends the same recording at a retry"
      (dictation/retry!)
      (is (= :writing (:stage (dictation/current))))
      (is (nil? (:problem (dictation/current))))
      (is (identical? (:file (first (:asked @world))) (:file (second (:asked @world))))))
    (testing "is needed for a retry"
      (dictation/retry!)
      (is (= 2 (count (:asked @world)))))))


(deftest links-to-pages
  (run-test-sync
    (outside!)
    (testing "are offered for the new text, where it is in the block"
      (hear! note "Call Ann" "about Backup")
      (is (= ["/mentions" {:text " about Backup"}] ((juxt :path :body) (peek (:asked @world)))))
      (answer! :on-success {:mentions [{:title "Backup" :start 7 :end 13 :sure true}]})
      (is (= {:uid note :offers [{:title "Backup" :said "Backup" :at 15 :new false :picked true}]} (link-offers/current))))
    (testing "make room for the next dictation"
      (start! note "")
      (is (nil? (link-offers/current))))))


(deftest stopping
  (run-test-sync
    (outside!)
    (testing "changes nothing before Athens listens"
      (dictation/stop!)
      (is (nil? (dictation/current)))
      (start! note "")
      (dictation/stop!)
      (is (= :asking (:stage (dictation/current)))))
    (testing "happens too when the browser ends the recording"
      (allow!)
      (.stop (peek (:recorders @world)))
      (is (= :writing (:stage (dictation/current))))
      (is (= 1 (count (:asked @world)))))))


(deftest the-longest-dictation
  (run-test-sync
    (outside!)
    (testing "stops by itself, and its text follows"
      (let [set-timeout js/setTimeout
            timers      (atom {})]
        (set! js/setTimeout (fn [f milliseconds] (swap! timers assoc milliseconds f) 0))
        (try
          (start! note "")
          (allow!)
          (finally
            (set! js/setTimeout set-timeout)))
        (is (= :listening (:stage (dictation/current))))
        ((get @timers (:longest (dictation/current))))
        (is (= :writing (:stage (dictation/current))))
        (answer! :on-success {:text "Hello."})
        (is (= "Hello. Call Ann today." (text-of note)))))))


(deftest no-microphone
  (run-test-sync
    (outside!)
    (testing "ends the dictation and tells the user why"
      (start! note "")
      (refuse! "NotAllowedError")
      (is (nil? (dictation/current)))
      (start! note "")
      (refuse! "NotFoundError")
      (is (nil? (dictation/current)))
      (is (= ["Athens may not use the microphone" "No microphone"] (:told @world))))))


(deftest cancelling
  (run-test-sync
    (outside!)
    (testing "while the browser asks: the microphone goes off when it comes"
      (start! note "")
      (dictation/cancel!)
      (is (nil? (dictation/current)))
      (allow!)
      (is (not (microphone-on?)))
      (is (nil? (dictation/current))))
    (testing "while Athens listens: nothing is sent"
      (start! note "")
      (allow!)
      (dictation/cancel!)
      (is (nil? (dictation/current)))
      (is (not (microphone-on?)))
      (is (empty? (:asked @world))))
    (testing "while the text is made: it does not come, also not into the next dictation"
      (start! note "")
      (allow!)
      (dictation/stop!)
      (dictation/cancel!)
      (start! note "")
      (allow!)
      (dictation/stop!)
      (rf/dispatch (conj (:on-success (first (:asked @world))) {:text "Too late."}))
      (is (= "Call Ann today." (text-of note)))
      (is (= :writing (:stage (dictation/current))))
      (answer! :on-success {:text "Hello."})
      (is (= "Hello. Call Ann today." (text-of note))))))


(deftest where-the-text-goes
  (run-test-sync
    (outside!)
    (testing "after the text that was before the cursor, with a space on each side that needs one"
      (hear! note "Call" "or write to")
      (is (= "Call or write to Ann today." (text-of note))))
    (testing "no space where there is one, or before a full stop"
      (hear! note "Call or write to Ann today" "at noon")
      (is (= "Call or write to Ann today at noon." (text-of note)))
      (hear! note "Call " "Bob")
      (is (= "Call Bob or write to Ann today at noon." (text-of note))))
    (testing "to the end when the start of the block changed"
      (hear! note "Something else" "Done.")
      (is (= "Call Bob or write to Ann today at noon. Done." (text-of note))))
    (testing "into the block itself for its uid in an embed"
      (hear! (embeds/inside note "77") "" "Now:")
      (is (= "Now: Call Bob or write to Ann today at noon. Done." (text-of note))))))


(deftest a-block-that-is-being-edited
  (run-test-sync
    (outside!)
    (testing "gets the text in its editor, and the cursor stays where the user has it"
      (with-editor note "Call Ann today. And"
        (fn [textarea]
          (.focus textarea)
          (.setSelectionRange textarea 19 19)
          (hear! note "Call Ann" "or Bob")
          (is (= "Call Ann or Bob today. And" (.-value textarea)))
          (is (= [26 26] [(.-selectionStart textarea) (.-selectionEnd textarea)]))
          (.setSelectionRange textarea 4 4)
          (hear! note "Call Ann or Bob today." "Soon.")
          (is (= 4 (.-selectionStart textarea))))))
    (testing "gets it without taking the focus from another field"
      (with-editor note "Call Ann today."
        (fn [textarea]
          (let [heard (atom [])]
            (.addEventListener js/document.body "input" #(swap! heard conj (.. % -target -value)) #js {:once true})
            (.blur textarea)
            (hear! note "Call Ann today." "Hello.")
            (is (= ["Call Ann today. Hello."] @heard))
            (is (not= textarea js/document.activeElement))))))))


(deftest when-there-is-no-place-for-the-text
  (run-test-sync
    (outside!)
    (testing "a message offers it when the block is gone"
      (hear! gone "" "Hello.")
      (is (= ["Hello."] (:offered @world)))
      (is (nil? (dictation/current))))
    (testing "a message says that nothing was heard, and the block stays as it is"
      (hear! note "" "")
      (is (= ["Nothing was heard"] (:told @world)))
      (is (= "Call Ann today." (text-of note)))
      (is (nil? (dictation/current))))))


(deftest the-microphone-button
  (run-test-sync
    (outside!)
    (testing "is not there without a speech service"
      (is (nil? (dictation/button))))
    (testing "starts, gives up what waits for the microphone, and stops"
      (swap! rf-db/app-db session/signed-in {:transcription-enabled true})
      (is (= :none (dictation/button)))
      (dictation/press!)
      (is (= :asking (dictation/button)))
      (dictation/press!)
      (is (= :none (dictation/button)))
      (dictation/press!)
      (allow!)
      (is (= :listening (dictation/button)))
      (dictation/press!)
      (is (= :writing (dictation/button))))
    (testing "does nothing while the text is made, and when it failed"
      (dictation/press!)
      (is (= :writing (dictation/button)))
      (answer! :on-failure {:status 0 :body nil})
      (dictation/press!)
      (is (= :failed (dictation/button))))))


(defn- speak!
  "A whole dictation with the microphone button."
  [text]
  (dictation/press!)
  (allow!)
  (let [{:keys [place]} (dictation/current)]
    (dictation/press!)
    (answer! :on-success {:text text})
    place))


(defn- open!
  "The page or block `uid` is open."
  [uid]
  (swap! rf-db/app-db assoc :current-route {:data {:name :page} :path-params {:id uid}}))


(defn- under
  "The texts right under a page or block."
  [eid]
  (map text-of (common-db/get-children-uids @db/dsdb eid)))


(deftest the-place-of-the-text
  (run-test-sync
    (outside!)
    (rf/reg-event-fx :resolve-transact-forward
                     (fn [_ [_ event]] (atomic-resolver/resolve-transact! db/dsdb event) nil))
    (rf/reg-event-fx :check-for-mentions (constantly nil))
    (let [notes (common-db/get-page-uid @db/dsdb "Notes")
          today (:title (dates/get-day))]
      (testing "is the cursor"
        (with-editor note "Call Ann today."
          (fn [textarea]
            (.. textarea -classList (add editor-elements/block-editor-class))
            (set! (.-id textarea) (editor-elements/editor-id note))
            (.focus textarea)
            (.setSelectionRange textarea 8 8)
            (is (= "After “Call Ann”" (speak! "or Bob")))
            (is (= "Call Ann or Bob today." (.-value textarea))))))
      (testing "is a new block at the end of the open page"
        (open! notes)
        (is (= "New block in Notes" (speak! "See [[Bob]].")))
        (is (= ["Call Ann today." "See [[Bob]]."] (under [:block/uid notes])))
        (is (some? (common-db/get-page-uid @db/dsdb "Bob")) "a page it links to is made"))
      (testing "is the last block when nothing is in it"
        (edit-graph! (atomic-ops/make-block-new-op "c05e8b6d4" {:page/title "Notes" :relation :last}))
        (speak! "Water the pears.")
        (is (= ["Call Ann today." "See [[Bob]]." "Water the pears."] (under [:block/uid notes]))))
      (testing "is under the block that is open"
        (open! note)
        (is (= "New block under “Call Ann today.”" (speak! "At noon.")))
        (is (= ["At noon."] (under [:block/uid note]))))
      (testing "is today's note when no page is open, also when that is not there yet"
        (swap! rf-db/app-db assoc :current-route {:data {:name :graph}})
        (is (= "New block in today’s note" (speak! "One.")))
        (speak! "Two.")
        (is (= ["One." "Two."] (under [:node/title today]))))
      (testing "stays the same when another page is opened"
        (open! notes)
        (dictation/press!)
        (allow!)
        (open! note)
        (dictation/press!)
        (answer! :on-success {:text "Last."})
        (is (= "Last." (last (under [:block/uid notes])))))
      (testing "is made only when the text comes"
        (dictation/press!)
        (allow!)
        (dictation/cancel!)
        (is (= ["At noon."] (under [:block/uid note]))))
      (testing "is nowhere when the page is gone: a message offers the text"
        (open! notes)
        (dictation/press!)
        (allow!)
        (dictation/press!)
        (edit-graph! (atomic-ops/make-page-remove-op "Notes"))
        (answer! :on-success {:text "Hello."})
        (is (= ["Hello."] (:offered @world)))))))


(deftest how-loud-it-is
  (testing "is not known without a recording"
    (is (nil? (dictation/loudness)))))


(deftest whether-an-element-is-in-the-controls
  (let [page (.createElement js/document "div")]
    (set! (.-innerHTML page)
          "<div class='dictation-bar'><button></button></div><div class='editing-bar'><p></p></div><i class='dictation-button'></i>")
    (testing "yes for the bar, what is in it and a microphone button, no for anything else"
      (is (= [true true true false]
             (map #(dictation/in-controls? (.querySelector page %)) [".dictation-bar" "button" "i" "p"]))))))


(deftest when-the-block-is-not-here-any-more-but-on-the-server
  (async done
         (let [server  @db/dsdb
               restore (rf/make-restore-fn)
               state   @rf-db/app-db
               toast   util/toast
               here!   (fn [change]
                         (d/transact! db/dsdb (records/tx @db/dsdb change))
                         (graph/told! @db/dsdb change change))]
           (outside!)
           (set! util/toast (constantly nil))
           (d/reset-conn! db/dsdb (records/graph (records/pages server)))
           (graph/forget!)
           (graph/told! @db/dsdb {:put (records/pages server)} {:put (records/pages server)})
           (graph/on-missing! (constantly true))
           (start! note "Call Ann today.")
           (-> (soon)
               (.then #(do (allow!) (soon)))
               (.then #(do (dictation/stop!) (soon)))
               (.then #(do (answer! :on-success {:text "Then Bob."}) (soon)))
               (.then (fn []
                        (is (= [] (:offered @world)) "nobody is told that the block is gone")
                        (here! {:put [(records/of server note)]})
                        (graph/answered! {:near note})
                        (soon)))
               (.then #(is (= "Call Ann today. Then Bob." (text-of note)) "the text goes into it once it is here"))
               (.catch #(is (nil? %)))
               (.finally (fn []
                           (graph/on-missing! (constantly false))
                           (graph/forget!)
                           (set! util/toast toast)
                           (restore)
                           (reset! rf-db/app-db state)
                           (done)))))))
