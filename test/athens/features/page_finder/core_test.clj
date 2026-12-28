(ns athens.features.page-finder.core-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.features.page-finder.core     :as page-finder]
    [clojure.string                       :as string]
    [clojure.test                         :refer [deftest is testing]]
    [datascript.core                      :as d]))


(defn- graph
  "A graph with these pages, and one page Notes with a block for each of `texts`."
  [titles & texts]
  (let [conn (common-db/create-conn)]
    (doseq [op (concat (map atomic-ops/make-page-new-op (cons "Notes" titles))
                       (mapcat (fn [i text]
                                 [(atomic-ops/make-block-new-op (str "b" i) {:page/title "Notes" :relation :last})
                                  (atomic-ops/make-block-save-op (str "b" i) text)])
                               (range)
                               texts))]
      (d/reset-conn! conn (:db (resolver/apply-event @conn (common-events/build-atomic-event op)))))
    @conn))


(defn- found
  "What `pages-in` finds, as [words of the text, title, sure?]."
  ([db text] (found db text nil))
  ([db text alike]
   (mapv (fn [{:keys [title start end sure?]}] [(subs text start end) title sure?])
         (page-finder/pages-in db text alike))))


(defn- scores
  "Stands in for a model. `near` maps a title to a map from texts to scores."
  [near]
  (fn [titles texts]
    (mapv (fn [text] (mapv #(get-in near [% text] 0.0) titles)) texts)))


(deftest names-of-pages
  (let [db (graph ["Home server" "Backup" "Server" "Boss" "Café Zoë" "@Ada Lovelace" "It" "Car"])]
    (testing "are found where the text says them, in the order of the text"
      (is (= [{:title "Backup" :start 4 :end 10 :sure? true} {:title "Car" :start 19 :end 22 :sure? true}]
             (page-finder/pages-in db "The backup for the car." nil))))
    (testing "count in capital letters or not, and with an s at the end or not"
      (is (= [["BACKUPS" "Backup" true] ["backup" "Backup" true] ["Backup's" "Backup" true]]
             (mapcat #(found db %) ["All BACKUPS failed" "a backup failed" "Backup's done"])))
      (is (= [["boss" "Boss" true]] (found db "my boss left")))
      (is (= [["café zoë" "Café Zoë" true]] (found db "at café zoë today"))))
    (testing "of a person need no @"
      (is (= [["Ada Lovelace" "@Ada Lovelace" true]] (found db "Ask Ada Lovelace."))))
    (testing "count only as whole words"
      (is (= [] (found db "carpet and scar"))))
    (testing "that are longer win over those in them"
      (is (= [["home server" "Home server" true]] (found db "the home server is hot")))
      (is (= [["server" "Server" true]] (found db "the server is hot"))))
    (testing "that are only a little word do not count"
      (is (= [] (found db "it is hot"))))
    (testing "are found once for each page, at the first place"
      (is (= [{:title "Car" :start 0 :end 3 :sure? true}] (page-finder/pages-in db "car after car" nil))))))


(deftest names-that-links-show
  (testing "are names of the page"
    (is (= [["Box in the basement" "Home server" true]]
           (found (graph ["Home server"] "see [box in the basement][[Home server]]") "Box in the basement is hot"))))
  (testing "do not count when links to two pages show them"
    (is (= [] (found (graph ["Home server" "Plex"] "[the box][[Home server]] and [the box][[Plex]]") "the box is hot"))))
  (testing "do not count before the title of another page"
    (is (= [["Plex" "Plex" true]] (found (graph ["Home server" "Plex"] "[Plex][[Home server]]") "Plex is slow")))))


(deftest other-words
  (let [db   (graph ["Home server" "Mortgage"])
        text "The box in the basement is hot. The loan is not."
        near {"Home server" {"box in the basement" 0.6 "box" 0.5 "The box in the basement is hot" 0.4}
              "Mortgage"    {"loan" 0.7 "The loan is not" 0.3}}]
    (testing "are found by meaning, and are not sure"
      (is (= [["box in the basement" "Home server" false] ["loan" "Mortgage" false]]
             (found db text (scores near)))))
    (testing "are not found without a way to compare"
      (is (= [] (found db text))))
    (testing "count only together with what the sentence is about"
      (is (= [["loan" "Mortgage" false]]
             (found db text (scores (assoc-in near ["Home server" "The box in the basement is hot"] 0.1))))))
    (testing "do not find a page that the text names, nor take the words of its name"
      (is (= [["loan" "Mortgage" false] ["home server" "Home server" true]]
             (found db "The loan for the home server" (scores {"Mortgage"    {"loan" 0.7 "home" 0.9 "The loan for the home server" 0.5}
                                                               "Home server" {"loan" 0.6 "The loan for the home server" 0.4}})))))
    (testing "are never more than five, the closest ones"
      (let [n     (range 7)
            title #(str "Page" (char (+ 65 %)))
            word  #(str "word" (char (+ 97 %)))]
        (is (= (map word (range 2 7))
               (map first (found (graph (map title n))
                                 (string/join ". " (map word n))
                                 (scores (into {} (for [i n] [(title i) {(word i) (+ 0.5 (* 0.05 i))}])))))))))))


(deftest pages-that-are-never-found
  (let [db (graph ["December 28, 2026" "athens/query" ":type/thing" "A [[B]]" "Status" "Task" "Car"])
        db (:db-after (d/with db [{:block/uid "b9" :block/string "y"}
                                  {:block/uid "p1" :block/key [:node/title "Status"] :block/property-of [:block/uid "b9"] :block/string "x"}
                                  {:db/id -1 :node/title ":type/properties" :block/uid "p2"}
                                  {:block/uid "p3" :block/key -1 :block/property-of [:node/title "Task"] :block/string ""}]))]
    (testing "are days, types, properties and those that Athens keeps"
      (is (= [["car" "Car" true]]
             (found db "December 28, 2026 athens/query :type/thing A [[B]] status task car"))))
    (testing "and so nobody is asked about them"
      (let [asked (atom nil)]
        (page-finder/pages-in db "something else" (fn [titles texts] (reset! asked (set titles)) (mapv (fn [_] (mapv (constantly 0.0) titles)) texts)))
        (is (= #{"Notes" "Car"} @asked))))))


(deftest nothing-to-find
  (testing "gives an empty list"
    (is (= [] (page-finder/pages-in (graph ["Car"]) "Milk." nil)))
    (is (= [] (page-finder/pages-in (graph ["Car"]) "..." (fn [_ _] (throw (Exception. "asked"))))))
    (is (= [] (page-finder/pages-in @(common-db/create-conn) "Milk" (fn [_ _] (throw (Exception. "asked"))))))))


(deftest names-that-could-be-pages
  (let [fresh (fn [db text & names]
                (mapv (fn [{:keys [title start end]}] [(subs text start end) title]) (page-finder/new-pages-in db text names)))
        db    (graph ["Home server" "Plex"] "the [box][[Home server]]")]
    (testing "come with their place, in the order of the text, where it says them first"
      (is (= [{:title "Ann Lee" :start 0 :end 7} {:title "Double-entry bookkeeping" :start 15 :end 39}]
             (page-finder/new-pages-in db "Ann Lee likes: double-entry bookkeeping. Ann Lee!" ["double-entry bookkeeping" "Ann Lee"]))))
    (testing "are as the text has them, however they came"
      (is (= [["ann lee" "Ann lee"]] (fresh db "to ann lee" " Ann Lee "))))
    (testing "keep a first word that has capitals of its own"
      (is (= [["iPhone case" "iPhone case"]] (fresh db "an iPhone case" "iPhone case"))))
    (testing "are in the text as entire words"
      (is (= [] (fresh db "The cart is full" "car" "Ada Lovelace" "..." ""))))
    (testing "are no names of pages, in any form"
      (is (= [["Jellyfin" "Jellyfin"]] (fresh db "plex's box, home servers, Jellyfin" "plex's" "box" "home servers" "Jellyfin"))))
    (testing "are no days or titles that Athens keeps"
      (is (= [] (fresh db "December 28, 2026 athens/query [[a b]]" "December 28, 2026" "athens/query" "[[a b]]"))))
    (testing "do not overlap: the first one given stays"
      (is (= [["heat pump" "Heat pump"]] (fresh db "a new heat pump" "heat pump" "new heat pump" "pump"))))
    (testing "are never more than five, the first ones"
      (is (= ["B" "C" "D" "E" "F"] (map second (fresh db "a b c d e f" "f" "e" "d" "c" "b" "a")))))))
