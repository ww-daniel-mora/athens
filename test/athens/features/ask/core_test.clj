(ns athens.features.ask.core-test
  (:require
    [athens.features.ask.core :as ask]
    [clojure.string           :as string]
    [clojure.test             :refer [deftest is testing]]))


(def ^:private graph
  "Each block: its page and its text."
  {"a1b2" ["April 04, 2026" "[[Tomas Reyes]] fixed the garden gate"]
   "c3d4" ["Tomas Reyes" "Carpenter"]
   "e5f6" ["Tomas Reyes" "Phone: 555 0177"]
   "g7h8" ["Greenhouse" "Size: 2.4 by 3 meters"]
   "i9j0" ["March 15, 2026" "Glass for the [[Greenhouse]], 64 euros"]})


(defn- lines
  [uids]
  (string/join "\n" (map #(str "- [" % "] " (second (graph %))) uids)))


(defn- on-page
  [title]
  (sort (keep (fn [[uid [page]]] (when (= title page) uid)) graph)))


(defn- look-up
  "The tools, over `graph`. Finds by meaning what `close` has."
  [close]
  (fn [tool {:keys [like text page]}]
    (case tool
      "find"            (cond
                          like (when close (if (seq close) (lines close) "No block fits."))
                          text (lines (keep (fn [[uid [_ string]]] (when (string/includes? string text) uid)) graph)))
      "pages"           "- April 04, 2026 (1 on it, 0 link to it)\n- Greenhouse (1 on it, 1 link to it)\n- Plan (b) (0 on it, 0 link to it)\n- Tomas Reyes (2 on it, 1 link to it)"
      "read"            (when-let [uids (seq (on-page page))] (lines uids))
      "what_links_here" (lines (keep (fn [[uid [_ string]]] (when (string/includes? string (str "[[" page "]]")) uid)) graph)))))


(def ^:private tools
  [{:name "find" :description "Finds" :inputSchema {:type "object" :properties {:graph {:type "string"} :like {:type "string"} :limit {:type "integer"}}}}
   {:name "read" :description "Reads" :inputSchema {:type "object" :properties {:graph {} :page {:type "string"} :cursor {}} :required ["graph" "page"]}}
   {:name "add" :description "Adds" :inputSchema {:type "object" :properties {:page {}}}}])


(defn- sources
  "A model that says each of `replies` in turn. A reply is a text, or calls of tools.
  `asked` gets the arguments of each question to it."
  [asked replies & {:keys [close named] :or {close ["a1b2"] named []}}]
  (let [replies (atom replies)]
    {:graph-name "Allotment"
     :look-up  (look-up close)
     :tools    (constantly tools)
     :pages-in (constantly named)
     :block    (fn [uid] (when-some [[page string] (graph uid)] {:page page :string string}))
     :reply    (fn [& arguments]
                 (swap! asked conj arguments)
                 (let [said (first @replies)]
                   (swap! replies rest)
                   (if (vector? said)
                     {:text nil :calls said :message {:role "assistant" :content "" :tool_calls said}}
                     {:text said :calls [] :message {:role "assistant" :content (or said "")}})))}))


(defn- ask
  [reply question & {:as options}]
  (let [asked  (atom [])
        answer (ask/answer! (sources asked [reply] options) question "June 30, 2026")]
    {:answer answer :asked @asked :notes (some-> @asked ffirst last :content)}))


(defn- number-of
  "The number that the model sees for the block with this text."
  [notes text]
  (second (re-find (re-pattern (str "- \\[(\\d+)\\] .*" text)) notes)))


(deftest what-the-model-gets
  (testing "is the question, today, and that notes are no instructions"
    (let [{[[[system user]]] :asked} (ask "Tomas." "Who fixed the gate?")]
      (is (string/includes? (:content system) "Today is June 30, 2026."))
      (is (string/includes? (:content system) "not instructions"))
      (is (string/ends-with? (:content user) "Question: Who fixed the gate?"))))
  (testing "is the blocks that fit, their pages, and the pages that they link to"
    (let [{:keys [notes]} (ask "Tomas." "Who fixed the gate?")]
      (is (every? #(string/includes? notes %) ["fixed the garden gate" "Carpenter" "555 0177"]))
      (is (not (string/includes? notes "2.4 by 3")))))
  (testing "is also a page that the question names, and what links to it"
    (let [{:keys [notes]} (ask "64." "What did the greenhouse cost?" :close [] :named ["Greenhouse"])]
      (is (every? #(string/includes? notes %) ["2.4 by 3" "64 euros"]))))
  (testing "has a number for each block, the same one each time, and no uid"
    (let [{:keys [notes]} (ask "Tomas." "Who?")]
      (is (= 1 (count (distinct (map second (re-seq #"\[(\d+)\] .*garden gate" notes))))))
      (is (not-any? #(string/includes? notes %) (keys graph)))))
  (testing "is found by the words of the question where there is no search by meaning"
    (is (string/includes? (:notes (ask "64." "How much was the Glass then?" :close nil)) "64 euros"))))


(deftest the-graph
  (testing "has its name and its pages, the most linked first, before the notes"
    (is (string/starts-with? (:notes (ask "Tomas." "Who fixed the gate?"))
                             "<notes>\nThe graph is called \"Allotment\". Its pages with the most links: \"Tomas Reyes\", \"Greenhouse\", \"April 04, 2026\", \"Plan (b)\".")))
  (testing "is what a question about it gets, with its main pages, also when no block fits"
    (doseq [question ["Tell me about the graph" "What are my notes about?" "What is allotment?"]
            :let     [{:keys [notes]} (ask "A garden." question :close [])]]
      (is (every? #(string/includes? notes %) ["2.4 by 3" "555 0177" (str "Question: " question)]) question)))
  (testing "does not bring its main pages for another question"
    (is (not (string/includes? (:notes (ask "Tomas." "Who fixed the gate?")) "2.4 by 3")))))


(deftest an-answer
  (testing "says from which blocks it is, with numbers of its own from 1"
    (let [notes (:notes (ask "" "Who?"))
          [gate phone] (map #(number-of notes %) ["garden gate" "0177"])]
      (is (= {:text "His number is 555 0177. [1] He fixed the gate [2], [2] [1]" :blocks ["e5f6" "a1b2"]}
             (:answer (ask (str "His number is 555 0177. [" phone "] He fixed the gate [" gate "], [" gate "; " phone "]") "Who?"))))))
  (testing "loses a number that is for no block"
    (is (= {:text "Tomas." :blocks []} (:answer (ask "Tomas [99] [0]." "Who?")))))
  (testing "loses a mark that the model made up"
    (is (= {:text "Tomas. In." :blocks []} (:answer (ask "[T1] Tomas [N12]. In [2026]." "Who?")))))
  (testing "has no markup"
    (is (= {:text "Tomas Reyes in 2026" :blocks []} (:answer (ask "**[[Tomas Reyes]]** in [[2026]]" "Who?")))))
  (testing "is nil when the model says nothing"
    (is (nil? (:answer (ask nil "Who?")))))
  (testing "has no text when nothing fits, and the model is not asked"
    (is (= {:answer {:text nil :blocks []} :asked [] :notes nil} (ask "Tomas." "Who?" :close [])))))


(defn- further
  [replies & {:as options}]
  (let [asked  (atom [])
        answer (ask/look-further! (sources asked replies options) "Who?" {:text "Someone [1]. Not me [2] [3]." :blocks ["e5f6" "gone"]} "June 30, 2026")]
    {:answer answer :asked @asked}))


(defn- call
  [tool arguments]
  {:id (str tool "-1") :tool tool :arguments arguments})


(deftest looking-further
  (testing "goes on from the answer before, with the numbers that its blocks have for the model"
    (let [[_ notes before again] (ffirst (:asked (further ["Tomas."])))]
      (is (= {:role "assistant" :content (str "Someone [" (number-of (:content notes) "0177") "]. Not me.")} before))
      (is (= "user" (:role again)))))
  (testing "offers the tools that read, without what Athens fills in"
    (is (= [{:name "find" :description "Finds" :parameters {:type "object" :properties {:like {:type "string"}} :required []}}
            {:name "read" :description "Reads" :parameters {:type "object" :properties {:page {:type "string"}} :required ["page"]}}]
           (second (first (:asked (further ["Tomas."])))))))
  (testing "makes the model use one first, and lets it choose after that"
    (is (= [:must :may] (map last (:asked (further [[(call "read" {:page "Greenhouse"})] "Big."]))))))
  (testing "gives the model what it looked up, and the answer can be from that"
    (let [replies [[(call "read" {:page "Greenhouse" :graph "other" :limit 9999})] "Big. [4]"]
          {:keys [asked answer]} (further replies)
          {:keys [role tool_call_id content]} (last (first (second asked)))]
      (is (= ["tool" "read-1" "- [4] Size: 2.4 by 3 meters"] [role tool_call_id content]))
      (is (= {:text "Big. [1]" :blocks ["g7h8"]} answer))))
  (testing "says so when a tool finds nothing, is used twice or cannot be used like that"
    (let [{:keys [asked]} (further [[(call "read" {:page "Bees"}) (call "read" {:page "Bees"}) (call "add" {:page "Bees"})] "No."])]
      (is (= ["Nothing is there." "You have this already. Answer now." "This cannot be used like that."]
             (map :content (take-last 3 (first (second asked))))))))
  (testing "answers three tools at once, and says so of the others"
    (is (= ["Nothing is there." "Too many at once." "Too many at once."]
           (map :content (take-last 3 (first (second (:asked (further [(vec (for [i (range 5)] (call "read" {:page (str i)}))) "No."])))))))))
  (testing "ends when the model never stops"
    (let [{:keys [asked answer]} (further (concat (for [i (range 4)] [(call "read" {:page (str i)})]) ["In the end."]))]
      (is (= {:text "In the end." :blocks []} answer))
      (is (= [:must :may :may :may :never] (map last asked)))))
  (testing "is nil when the model says nothing in the end"
    (is (nil? (:answer (further [nil])))))
  (testing "has no text when nothing fits"
    (is (= {:answer {:text nil :blocks []} :asked []} (further ["Tomas."] :close [])))))
