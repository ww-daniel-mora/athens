(ns athens.features.themes.core-test
  "What themes promise. What is on the screen is read from the root element, where the
  properties of a theme are."
  (:require
    [athens.features.themes.core :as themes]
    [cljs.test :refer-macros [deftest is testing use-fixtures]]
    [clojure.string :as string]
    [reagent.core :as r]))


(defn- open-athens!
  "As when the page is loaded, with `query` in the address."
  ([] (open-athens! ""))
  ([query]
   (let [before (.. js/window -location -href)]
     (.replaceState js/history nil "" (str (.. js/window -location -pathname) query))
     (themes/start!)
     (.replaceState js/history nil "" before))))


(defn- fresh-browser!
  []
  (.removeItem js/localStorage "athens/theme")
  (.removeItem js/localStorage "athens/themes")
  (.remove js/document.documentElement.classList "dark")
  (open-athens!))


(use-fixtures :each {:before fresh-browser! :after fresh-browser!})


(defn- shown
  [property]
  (.trim (.getPropertyValue (js/getComputedStyle js/document.documentElement) property)))


(defn- named
  [css-name & properties]
  (str ":root { --athens-name: \"" css-name "\"; " (string/join " " properties) " }"))


(defn- names
  []
  (mapv :name (themes/themes)))


(deftest the-themes-of-athens
  (testing "are listed with the default one first"
    (is (= [{:id "nameplate" :name "Nameplate" :own? false}
            {:id "folio" :name "Folio" :own? false}
            {:id "pebble" :name "Pebble" :own? false}
            {:id "hi-fi" :name "Hi-Fi" :own? false}
            {:id "console" :name "Console" :own? false}
            {:id "index" :name "Index" :own? false}]
           (themes/themes))))

  (testing "start with the default one"
    (is (= "nameplate" (themes/chosen)))
    (is (= "#fff" (shown "--athens-page"))))

  (testing "give the text of their file"
    (is (string/includes? (themes/css "index") "--athens-name: \"Index\""))
    (is (string/includes? (themes/css "hi-fi") "--athens-name: \"Hi-Fi\""))
    (is (nil? (themes/css "inde")))))


(deftest choosing
  (testing "shows the theme"
    (themes/choose! "folio")
    (is (= "folio" (themes/chosen)))
    (is (= "#f3ead8" (shown "--athens-page"))))

  (testing "gives what the theme leaves out from the default one"
    (is (= "transparent" (shown "--athens-line-at-top"))))

  (testing "has another look in the dark mode"
    (.add js/document.documentElement.classList "dark")
    (is (= "#1d1812" (shown "--athens-menu")))
    (.remove js/document.documentElement.classList "dark"))

  (testing "gives the browser's bars the color of the menus, and its scrollbars the lightness of the page"
    (let [meta (doto (js/document.createElement "meta") (.setAttribute "name" "theme-color"))]
      (.append js/document.head meta)
      (themes/choose! "index")
      (is (= "rgb(255, 255, 255)" (.getAttribute meta "content")))
      (is (= "light" js/document.documentElement.style.colorScheme))
      (themes/choose! "hi-fi")
      (is (= "rgb(43, 45, 51)" (.getAttribute meta "content")))
      (is (= "light" js/document.documentElement.style.colorScheme))
      (themes/add! (named "Night" "--athens-page: #000;") "night.css")
      (is (= "dark" js/document.documentElement.style.colorScheme))
      (.remove meta)))

  (testing "holds when Athens opens again"
    (themes/choose! "index")
    (open-athens!)
    (is (= "index" (themes/chosen)))
    (is (= "0" (shown "--athens-corner"))))

  (testing "changes nothing when there is no such theme"
    (themes/choose! "Index")
    (is (= "index" (themes/chosen)))
    (open-athens!)
    (is (= "index" (themes/chosen))))

  (testing "shows the default theme when the chosen one does not come with Athens any more"
    (.setItem js/localStorage "athens/theme" "classic")
    (open-athens!)
    (is (= "nameplate" (themes/chosen)))
    (is (= "#fff" (shown "--athens-page"))))

  (testing "goes back to the default theme"
    (themes/reset-choice!)
    (is (= "nameplate" (themes/chosen)))
    (open-athens!)
    (is (= "nameplate" (themes/chosen)))))


(def ^:private side-menu
  {:graph :left :find :left :days :left :pages :left :map :left :notifications :left
   :shortcuts :left :tasks :left :tools :top :dictate :top :references :below})


(deftest where-the-parts-are
  (testing "is at the left, with the page's own at the top, in the default theme"
    (is (= side-menu (themes/layout))))

  (testing "is what the chosen theme says, and else what the default theme says"
    (is (nil? (themes/add! (named "Mine" "--athens-place-shortcuts: top;" "--athens-place-dictate: bottom;") "mine.css")))
    (is (= (assoc side-menu :shortcuts :top :dictate :bottom) (themes/layout))))

  (testing "is the left menu for what a theme puts behind the button, while there is a left menu"
    (is (nil? (themes/add! (named "Mine" "--athens-place-map: menu;" "--athens-place-tasks: second;") "mine.css")))
    (is (= (assoc side-menu :tasks :second) (themes/layout))))

  (testing "has no left menu for the graph alone"
    (themes/choose! "index")
    (is (= {:graph :top :find :top :days :top :pages :top :map :top :notifications :top
            :shortcuts :second :tasks :second :tools :top :dictate :top :references :below}
           (themes/layout)))
    (let [away (for [part ["find" "days" "pages" "map" "notifications" "shortcuts" "tasks"]]
                 (str "--athens-place-" part ": menu;"))]
      (is (nil? (themes/add! (apply named "Mine" away) "mine.css")))
      (is (= {:graph :top :find :menu :days :menu :pages :menu :map :menu
              ;; What is new keeps a button of its own.
              :notifications :top
              :shortcuts :menu :tasks :menu :tools :top :dictate :top :references :below}
             (themes/layout)))))

  (testing "is refused when a place does not exist, when it would hide the microphone, and in the dark mode only"
    (let [before (themes/layout)]
      (is (string/includes? (themes/add! (named "Bad" "--athens-place-map: right;") "bad.css") "--athens-place-map"))
      (is (string/includes? (themes/add! (named "Bad" "--athens-place-dictate: menu;") "bad.css") "top, second, bottom"))
      (is (string/includes? (themes/add! (str (named "Bad" "--athens-page: #fff;") ".dark { --athens-place-map: top; }") "bad.css")
                            ":root"))
      (is (= before (themes/layout)))))

  (testing "is followed by a view"
    (let [seen (atom [])
          track (r/track! #(swap! seen conj (:shortcuts (themes/layout))))]
      (themes/choose! "nameplate")
      (r/flush)
      (themes/choose! "console")
      (r/flush)
      (r/dispose! track)
      (is (= [:menu :left :second] @seen)))))


(deftest a-way-out
  (testing "is ?theme=default in the address"
    (themes/add! (named "Black" "--athens-page: #000;" "--athens-text: #000;") "black.css")
    (open-athens! "?theme=default")
    (is (= "nameplate" (themes/chosen)))
    (is (= "#fff" (shown "--athens-page"))))

  (testing "holds without it, and keeps the added themes"
    (open-athens!)
    (is (= "nameplate" (themes/chosen)))
    (is (= "Black" (last (names)))))

  (testing "is not any other word"
    (themes/choose! "folio")
    (open-athens! "?theme=index")
    (is (= "folio" (themes/chosen)))))


(deftest adding
  (testing "shows the theme, and lists it last"
    (is (nil? (themes/add! (named "Zinc" "--athens-page: #abcdef;") "a.css")))
    (is (nil? (themes/add! (named "Amber" "--athens-page: #fedcba;") "b.css")))
    (is (= ["Nameplate" "Folio" "Pebble" "Hi-Fi" "Console" "Index" "Zinc" "Amber"] (names)))
    (is (= [true true] (map :own? (drop 6 (themes/themes)))))
    (is (= (:id (last (themes/themes))) (themes/chosen)))
    (is (= "#fedcba" (shown "--athens-page"))))

  (testing "keeps the file as it was"
    (is (= (named "Amber" "--athens-page: #fedcba;") (themes/css (themes/chosen)))))

  (testing "holds when Athens opens again"
    (open-athens!)
    (is (= ["Zinc" "Amber"] (drop 6 (names))))
    (is (= "#fedcba" (shown "--athens-page"))))

  (testing "replaces an added theme with the same name, in its place"
    (is (nil? (themes/add! (named "Zinc" "--athens-page: #123456;") "other.css")))
    (is (= ["Zinc" "Amber"] (drop 6 (names))))
    (is (= "#123456" (shown "--athens-page"))))

  (testing "leaves a theme of Athens alone when the name is the same"
    (is (nil? (themes/add! (named "Folio" "--athens-page: #010203;") "folio.css")))
    (is (= ["Folio" "Pebble" "Hi-Fi" "Console" "Index" "Zinc" "Amber" "Folio"] (rest (names))))
    (is (= "#010203" (shown "--athens-page")))
    (themes/choose! "folio")
    (is (= "#f3ead8" (shown "--athens-page"))))

  (testing "takes the name of the file when the theme has none"
    (themes/add! ":root { --athens-page: #111111; }" "My look.css")
    (is (= "My look" (last (names)))))

  (testing "keeps a theme that another tab added"
    (.setItem js/localStorage "athens/themes"
              (js/JSON.stringify (clj->js [{:name "Tab" :css (named "Tab" "--athens-page: #eee;")}])))
    (themes/add! (named "Here" "--athens-page: #ddd;") "here.css")
    (is (= ["Tab" "Here"] (drop 6 (names))))))


(deftest what-is-not-a-theme
  (doseq [[css words]
          {""                                                               "no property of a theme"
           "Dear diary"                                                     "no property of a theme"
           ".dark { --athens-page: #000; }"                                 "no property of a theme"
           ":root { --athens-pge: #000; }"                                  "--athens-pge"
           ":root { color: red; }"                                          "color"
           ":root { --athens-page: #000 !important; }"                      "!important"
           ":root { --athens-page: #000; } .toolbar { --athens-page: red; }" ".toolbar"
           ":root { --athens-page: #000; } @media print { :root { --athens-page: red; } }" "@media"
           ":root { --athens-page: #000; & a { color: red; } }"             "inside another"
           "@import \"https://a.example/b.css\"; :root { --athens-page: #000; }" "@import"
           ":root { --athens-page-image: url(https://a.example/b.png); }"   "from outside"
           ":root { --athens-page-image: URL('//a.example/b.png'); }"       "from outside"
           ":root { --athens-page-image: image-set(\"https://a.example/b.png\" 1x); }" "image-set()"
           ":root { --athens-page-image: \\75rl(https://a.example/b.png); }" "backslash"
           "@font-face { font-family: A; src: url(https://a.example/a.woff2); } :root { --athens-font: A; }" "from outside"
           (named "Big" (str "--athens-font: \"" (apply str (repeat 1000001 "a")) "\";")) "1 MB"}]
    (testing (str "is refused with words that say why: " (subs css 0 (min 60 (count css))))
      (let [answer (themes/add! css "a.css")]
        (is (string? answer))
        (is (string/includes? (str answer) words)))
      (is (= 6 (count (themes/themes))))
      (is (= "nameplate" (themes/chosen))))))


(deftest what-a-theme-can-hold
  (testing "is its own typefaces and pictures, inside the file"
    (is (nil? (themes/add! (str "@font-face { font-family: Mine; src: url(\"data:font/woff2;base64,AAAA\"); }"
                                ":root { --athens-font: Mine; --athens-page-image: url(\"data:image/png;base64,AAAA\"); }")
                           "mine.css")))
    (is (string/includes? (shown "--athens-page-image") "data:image/png"))
    (is (string/includes? (.-textContent (js/document.getElementById "athens-theme")) "@font-face"))))


(deftest a-browser-without-room
  (testing "says so, and nothing changes"
    (let [own (js/Object.getOwnPropertyDescriptor js/Storage.prototype "setItem")]
      (js/Object.defineProperty js/Storage.prototype "setItem"
                                #js {:configurable true :writable true
                                     :value        (fn [] (throw (js/Error. "QuotaExceededError")))})
      (let [answer (themes/add! (named "Zinc" "--athens-page: #abcdef;") "a.css")]
        (js/Object.defineProperty js/Storage.prototype "setItem" own)
        (is (string/includes? (str answer) "no room"))
        (is (= 6 (count (themes/themes))))
        (is (= "#fff" (shown "--athens-page")))))))


(deftest removing
  (themes/add! (named "Zinc" "--athens-page: #abcdef;") "a.css")
  (let [zinc (themes/chosen)]
    (themes/add! (named "Amber" "--athens-page: #fedcba;") "b.css")
    (let [amber (themes/chosen)]
      (testing "leaves the chosen theme when it is another one"
        (themes/remove! zinc)
        (is (= ["Amber"] (drop 6 (names))))
        (is (= amber (themes/chosen))))

      (testing "goes back to the default theme when it was the chosen one"
        (themes/remove! amber)
        (is (= 6 (count (names))))
        (is (= "nameplate" (themes/chosen)))
        (is (= "#fff" (shown "--athens-page"))))

      (testing "holds when Athens opens again"
        (open-athens!)
        (is (= 6 (count (names)))))

      (testing "changes nothing for a theme of Athens, or one that is not there"
        (themes/choose! "index")
        (themes/remove! "index")
        (themes/remove! amber)
        (is (= 6 (count (names))))
        (is (= "index" (themes/chosen)))))))


(deftest a-damaged-browser-entry
  (testing "leaves the themes of Athens, and those that can still be read"
    (doseq [[kept left] {"{" [] "{\"a\":1}" [] "null" []
                         "[{\"name\":\"A\",\"css\":\"nothing\"},{\"name\":\"B\",\"css\":\":root{--athens-page:red}\"}]" ["B"]}]
      (.setItem js/localStorage "athens/themes" kept)
      (open-athens!)
      (is (= left (drop 6 (names))) kept)))

  (testing "shows the default theme when the chosen one is gone"
    (.setItem js/localStorage "athens/theme" "own/Gone")
    (open-athens!)
    (is (= "nameplate" (themes/chosen)))))


(deftest the-style-of-one-element
  (testing "has the properties of the theme in one mode"
    (is (= "#f3ead8" (aget (themes/style "folio" false) "--athens-page")))
    (is (= "#1d1812" (aget (themes/style "folio" true) "--athens-page"))))

  (testing "has those of the default theme for what is left out, in the same mode"
    (is (= "transparent" (aget (themes/style "folio" false) "--athens-line-at-top")))
    (is (= "#ff6961" (aget (themes/style "folio" true) "--athens-alert"))))

  (testing "is that of the default theme when there is no such theme"
    (is (= "#fff" (aget (themes/style "nothing" false) "--athens-page")))))


(deftest a-view
  (testing "follows the themes and the choice"
    (let [seen (atom [])
          view (r/track! #(swap! seen conj [(count (themes/themes)) (themes/chosen)]))]
      (themes/choose! "index")
      (r/flush)
      (themes/add! (named "Zinc" "--athens-page: #abcdef;") "a.css")
      (r/flush)
      (themes/remove! (themes/chosen))
      (r/flush)
      (r/dispose! view)
      (is (= [[6 "nameplate"] [6 "index"] [7 "own/Zinc"] [6 "nameplate"]] @seen)))))
