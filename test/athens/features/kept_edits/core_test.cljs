(ns athens.features.kept-edits.core-test
  (:require
    [athens.common-events              :as common-events]
    [athens.common-events.graph.atomic :as atomic-ops]
    [athens.features.kept-edits.core   :as kept-edits]
    [cljs.test                         :refer-macros [async deftest is]]))


(defn- edit
  [string]
  (common-events/build-atomic-event (atomic-ops/make-block-save-op "a" string)))


(defn- check
  "Runs the steps one after the other. Each gives a promise or nil. Cleans up after that."
  [done & steps]
  (-> (reduce (fn [before step] (.then before step)) (js/Promise.resolve) steps)
      (.catch #(is (nil? %)))
      (.then #(js/Promise.all #js [(kept-edits/forget-all! "ann") (kept-edits/forget-all! "ben")]))
      (.finally done)))


(deftest edits-are-there-until-they-are-answered
  (async done
         (let [[one two three] (map edit ["one" "two" "three"])]
           (check done
                  #(kept-edits/read "ann")
                  #(do (is (= [] %))
                       (kept-edits/keep-only! "ann" [one two])
                       (is (kept-edits/can-keep?))
                       (is (not (kept-edits/all-kept?)) "not yet: that takes a moment")
                       (kept-edits/read "ann"))
                  #(do (is (= [one two] %) "the same events, in the order in which they were made")
                       (is (kept-edits/all-kept?))
                       (kept-edits/keep-only! "ann" [one two three])
                       (kept-edits/keep-only! "ann" [two three])
                       (kept-edits/read "ann"))
                  #(is (= [two three] %))))))


(deftest the-clock-can-be-set-back
  (async done
         (let [[one two] (map edit ["one" "two"])
               now       js/Date.now]
           (check done
                  #(kept-edits/read "ann")
                  #(do (kept-edits/keep-only! "ann" [one])
                       (set! js/Date.now (constantly 5))
                       (kept-edits/keep-only! "ann" [one two])
                       (set! js/Date.now now)
                       (kept-edits/read "ann"))
                  #(is (= [one two] %))))))


(deftest a-page-that-is-left-leaves-its-edits
  (async done
         (let [[one two] (map edit ["one" "two"])]
           (check done
                  #(kept-edits/read "ann")
                  #(do (kept-edits/keep-only! "ann" [one])
                       (kept-edits/let-go!)
                       (kept-edits/keep-only! "ann" [two])
                       (kept-edits/keep-only! "ann" [])
                       (kept-edits/kept-ids "ann"))
                  #(do (is (= #{(str (:event/id one))} %) "only its own edits go away with their answers")
                       (kept-edits/read "ann"))
                  #(do (is (= [one] %))
                       (kept-edits/keep-only! "ann" [])
                       (kept-edits/read "ann"))
                  #(is (= [] %) "those that were read are its own")))))


(deftest edits-of-someone-else-are-not-given
  (async done
         (let [[one two] (map edit ["one" "two"])]
           (check done
                  #(kept-edits/read "ann")
                  #(do (kept-edits/keep-only! "ann" [one])
                       (kept-edits/read "ben"))
                  #(do (is (= [] %))
                       (kept-edits/keep-only! "ben" [two])
                       (kept-edits/forget-all! "ben"))
                  #(do (is (not (kept-edits/can-keep?)) "who logged out leaves nothing more")
                       (kept-edits/keep-only! "ben" [two])
                       (kept-edits/read "ben"))
                  #(do (is (= [] %))
                       (kept-edits/read "ann"))
                  #(is (= [one] %))))))


(deftest another-tab-forgets-the-edits
  (async done
         (let [other (js/BroadcastChannel. "athens-kept-edits")
               say   (fn [owner]
                       (.postMessage other owner)
                       (js/Promise. (fn [resolve] (js/setTimeout resolve 100))))]
           (check done
                  #(kept-edits/read "ann")
                  #(say "ben")
                  #(do (is (kept-edits/can-keep?))
                       (say "ann"))
                  #(do (is (not (kept-edits/all-kept?)))
                       (.close other))))))
