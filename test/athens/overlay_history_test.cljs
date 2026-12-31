(ns athens.overlay-history-test
  "What components/utils/overlayHistory promises about the browser's history."
  (:require
    ["/components/utils/overlayHistory" :refer [coverPage goBack leavePage uncoverPage]]
    [cljs.test :refer-macros [async deftest is testing]]))


(def ^:private start (.-href js/location))


(defn- page
  []
  (subs (.-href js/location) (count start)))


(defn- open-page!
  "Adds a page to the history, as the router does."
  [hash]
  (.pushState js/history nil "" (str start hash)))


(def ^:private entry-goes
  "How long the entry of something closed stays, and a little."
  400)


(defn- steps
  "Runs each of `fs` once the browser has done what the one before asked for. A number
  among them is a longer wait, in milliseconds."
  [done [f & fs]]
  (cond
    (number? f) (js/setTimeout #(steps done fs) f)
    f           (do (f)
                    (js/setTimeout #(steps done fs) 200))
    :else       (do (.pushState js/history nil "" start)
                    (done))))


(defn- back!
  []
  (.back js/history))


(deftest closing
  (testing "takes the entry out, also twice before the browser has done so"
    (async done
           (steps done
                  [#(do (open-page! "#before")
                        (open-page! "#here"))
                   #(do ((coverPage (fn [])))
                        ((coverPage (fn []))))
                   entry-goes
                   #(is (= ["#here" nil] [(page) (some-> js/history .-state .-athensOverlay)]))
                   back!
                   #(is (= "#before" (page)))]))))


(deftest back
  (testing "closes the last thing opened, adds no entry, and then leaves the page"
    (async done
           (let [closed (atom [])
                 length (atom nil)]
             (steps done
                    [#(do (open-page! "#before")
                          (open-page! "#here")
                          (coverPage (fn [] (swap! closed conj :drawer)))
                          (coverPage (fn [] (swap! closed conj :dialog)))
                          (reset! length (.-length js/history)))
                     back!
                     #(is (= [[:dialog] "#here"] [@closed (page)]))
                     back!
                     #(is (= [[:dialog :drawer] "#here"] [@closed (page)]))
                     #(is (= @length (.-length js/history)))
                     back!
                     #(is (= "#before" (page)))])))))


(deftest going-to-a-page
  (testing "closes what is open, and back returns to the page under it"
    (async done
           (let [closed (atom [])]
             (steps done
                    [#(do (open-page! "#here")
                          (coverPage (fn [] (swap! closed conj :drawer)))
                          (coverPage (fn [] (swap! closed conj :dialog))))
                     #(leavePage (fn [on-overlay?]
                                   (is on-overlay?)
                                   (.replaceState js/history nil "" (str start "#next"))))
                     #(is (= [#{:drawer :dialog} "#next"] [(set @closed) (page)]))
                     back!
                     #(is (= "#here" (page)))
                     #(is (nil? (some-> js/history .-state .-athensOverlay)))])))))


(deftest closing-and-opening-in-one-go
  (testing "leaves one entry, for what is open now"
    (async done
           (let [closed (atom [])]
             (steps done
                    [#(open-page! "#here")
                     #(let [close! (coverPage (fn []))]
                        (close!)
                        (coverPage (fn [] (swap! closed conj :search))))
                     back!
                     #(is (= [[:search] "#here"] [@closed (page)]))])))))


(deftest closing-and-opening-a-moment-later
  (testing "hands the entry over, so that back closes at once what an event opened"
    (async done
           (let [closed (atom [])]
             (steps done
                    [#(open-page! "#here")
                     #(let [close! (coverPage (fn []))]
                        (close!)
                        (js/setTimeout
                          (fn []
                            (coverPage (fn [] (swap! closed conj :help)))
                            (back!))
                          100))
                     #(is (= [[:help] "#here"] [@closed (page)]))])))))


(deftest back-right-after-closing
  (testing "leaves the page, when nothing else is open"
    (async done
           (steps done
                  [#(do (open-page! "#before")
                        (open-page! "#here")
                        ((coverPage (fn [])))
                        (back!))
                   #(is (= "#before" (page)))]))))


(deftest back-right-after-closing-the-upper-one
  (testing "closes what is under it, and stays on the page"
    (async done
           (let [closed (atom [])]
             (steps done
                    [#(do (open-page! "#before")
                          (open-page! "#here")
                          (coverPage (fn [] (swap! closed conj :drawer)))
                          ((coverPage (fn [] (swap! closed conj :dialog))))
                          (back!))
                     #(is (= [[:drawer] "#here"] [@closed (page)]))])))))


(deftest going-to-a-page-right-after-closing
  (testing "leaves one entry for each page, so that back returns to the one before"
    (async done
           (steps done
                  [#(do (open-page! "#before")
                        (open-page! "#here")
                        ((coverPage (fn [])))
                        (leavePage (fn [on-overlay?]
                                     (is on-overlay?)
                                     (.replaceState js/history nil "" (str start "#next"))))
                        (back!))
                   #(is (= "#here" (page)))]))))


(deftest going-back
  (testing "closes what is open, and goes to the page before"
    (async done
           (let [closed (atom [])]
             (steps done
                    [#(do (open-page! "#before")
                          (open-page! "#here")
                          (coverPage (fn [] (swap! closed conj :drawer)))
                          (coverPage (fn [] (swap! closed conj :dialog))))
                     goBack
                     #(is (= [#{:drawer :dialog} "#before"] [(set @closed) (page)]))])))))


(deftest going-to-the-page-that-is-there
  (testing "closes what is open and stays, and back leaves the page"
    (async done
           (let [closed (atom [])]
             (steps done
                    [#(do (open-page! "#before")
                          (open-page! "#here"))
                     #(reset! closed [(coverPage (fn [] ((first @closed)) (swap! closed conj :drawer)))])
                     uncoverPage
                     #(is (= [:drawer "#here"] [(last @closed) (page)]))
                     back!
                     #(is (= "#before" (page)))])))))


(deftest closing-over-an-embedded-page
  (testing "takes the entry out, also when a link in the embedded page was followed"
    (async done
           (let [frame   (.createElement js/document "iframe")
                 close!  (atom nil)
                 length  (atom nil)
                 opened? (atom false)]
             (set! (.-srcdoc frame) "a page")
             (steps done
                    [#(do (.append (.-body js/document) frame)
                          (open-page! "#here"))
                     #(reset! close! (coverPage (fn [])))
                     #(do (reset! length (.-length js/history))
                          (set! (.. frame -contentWindow -location -hash) "#followed"))
                     #(is (= (inc @length) (.-length js/history)))
                     #(@close!)
                     entry-goes
                     #(leavePage (fn [on-overlay?]
                                   (is (not on-overlay?))
                                   (reset! opened? true)))
                     #(is @opened?)
                     #(.remove frame)])))))
