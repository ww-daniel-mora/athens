(ns ^:no-doc athens.features.dictation.impl.recorder
  "The microphone. One recording at a time, which goes by the id of its dictation.
  A recording stays here until the next one starts or `forget!` drops it."
  (:require
    [re-frame.core :as rf]))


;; Speech needs no more than this, and five minutes of it are about 1.2 MB.
(def ^:private bits-per-second 32000)


;; `{:id :recorder :stream :timer :sound :meter :lock}`.
(defonce ^:private recording (atom nil))


(def ^:private kinds ["audio/webm;codecs=opus" "audio/mp4" "audio/ogg;codecs=opus"])


(defn possible?
  "Checks whether this browser can record here. A page that did not come over HTTPS
  gets no microphone, except on localhost."
  []
  (boolean (and (some-> js/navigator .-mediaDevices .-getUserMedia)
                (exists? js/MediaRecorder))))


(defn- now?
  [id]
  (= id (:id @recording)))


;; The browser asks before it closes or leaves a page that would lose a recording.
(defn- warn-of-loss
  [e]
  (.preventDefault e)
  (set! (.-returnValue e) ""))


(defn- let-go!
  "Turns the microphone off, and lets the screen go dark again."
  [{:keys [stream timer meter lock]}]
  (js/clearTimeout timer)
  (some-> meter :context .close)
  (some-> lock (.then #(.release ^js %)) (.catch (constantly nil)))
  (when stream
    (doseq [track (array-seq (.getTracks ^js stream))]
      (.stop ^js track))))


(defn forget!
  "Turns the microphone off and drops the recording."
  []
  (let [{:keys [recorder] :as old} @recording]
    (reset! recording nil)
    (.removeEventListener js/window "beforeunload" warn-of-loss)
    (when (and recorder (not= "inactive" (.-state ^js recorder)))
      (.stop ^js recorder))
    (let-go! old)))


(defn- meter-of
  "What measures how loud `stream` is, or nil where the browser has no such thing."
  [stream]
  (try
    (let [context  (js/AudioContext.)
          analyser (.createAnalyser context)]
      (set! (.-fftSize analyser) 1024)
      (.connect (.createMediaStreamSource context stream) analyser)
      {:context context :analyser analyser :samples (js/Float32Array. 1024)})
    (catch :default _
      nil)))


(defn loudness
  "How loud it is at the microphone now, from 0 to 1, or nil when that is not known."
  []
  (when-let [{:keys [^js context ^js analyser samples]} (:meter @recording)]
    (when (= "running" (.-state context))
      (.getFloatTimeDomainData analyser samples)
      (js/Math.sqrt (/ (areduce samples i sum 0 (+ sum (* (aget samples i) (aget samples i))))
                       (alength samples))))))


(defn- keep-screen-on!
  "A phone that locks ends the recording. Returns a promise, or nil where the browser
  cannot do it."
  []
  (some-> js/navigator .-wakeLock (.request "screen")))


(defn- record!
  [id stream longest on-recorded]
  (let [kind     (first (filter #(.isTypeSupported js/MediaRecorder %) kinds))
        recorder (js/MediaRecorder. stream (clj->js (cond-> {:audioBitsPerSecond bits-per-second}
                                                      kind (assoc :mimeType kind))))
        chunks   #js []]
    (set! (.-ondataavailable ^js recorder)
          (fn [e] (when (pos? (.. e -data -size)) (.push chunks (.-data e)))))
    ;; This also happens without `stop!`, as when the microphone is unplugged.
    (set! (.-onstop ^js recorder)
          (fn []
            (when (now? id)
              (let-go! @recording)
              (swap! recording assoc :sound (js/Blob. chunks #js {:type (.-mimeType ^js recorder)}))
              (rf/dispatch on-recorded))))
    ;; In pieces, so that a recording that breaks off keeps what it had.
    (.start ^js recorder 1000)
    (swap! recording assoc
           :recorder recorder
           :meter    (meter-of stream)
           :lock     (keep-screen-on!)
           :timer    (js/setTimeout #(when (= "recording" (.-state ^js recorder)) (.stop ^js recorder)) longest))))


(defn start!
  "Asks for the microphone and records from it for `longest` milliseconds at most.
  Dispatches `on-started` when it records, `on-recorded` when the sound is there,
  and `on-refused` with the name of the error when there is no microphone."
  [{:keys [id longest on-started on-recorded on-refused]}]
  (forget!)
  (reset! recording {:id id})
  (.addEventListener js/window "beforeunload" warn-of-loss)
  (let [refused (fn [error]
                  (when (now? id)
                    (forget!)
                    (rf/dispatch (conj on-refused (.-name error)))))]
    (.then (.getUserMedia (.-mediaDevices js/navigator) #js {:audio true})
           (fn [stream]
             (if (now? id)
               (try
                 (swap! recording assoc :stream stream)
                 (record! id stream longest on-recorded)
                 (rf/dispatch on-started)
                 (catch :default error
                   (refused error)))
               (let-go! {:stream stream})))
           refused)))


(defn stop!
  "Ends the recording. Its sound follows."
  []
  (when-let [recorder (:recorder @recording)]
    (when (not= "inactive" (.-state ^js recorder))
      (.stop ^js recorder))))


(defn sound
  "The recorded sound, as a Blob."
  []
  (:sound @recording))
