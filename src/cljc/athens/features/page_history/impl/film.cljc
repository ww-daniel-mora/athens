(ns ^:no-doc athens.features.page-history.impl.film
  "The change from one version of a page to the next, as somebody typing it.

  The log has the text before and after each change. The keys that were pressed are
  not known, so this takes the shortest way: what differs is deleted, then typed."
  (:require
    [athens.common-db :as common-db]))


(defn lines
  "The blocks of a page from top to bottom, as `{:uid :depth :key :text}`. `:key` is
  the name of a property, nil for any other block."
  [document]
  (letfn [(below
            [{:block/keys [children properties]} depth]
            (concat (mapcat (fn [[key block]] (line block depth key))
                            (sort-by first (apply dissoc properties common-db/conversation)))
                    (mapcat #(line % depth nil) children)))
          (line
            [{:block/keys [uid string] :as block} depth key]
            (cons {:uid uid :depth depth :key key :text (or string "")}
                  (below block (inc depth))))]
    (vec (below document 0))))


(def ^:private deleted-at-once 3)
(def ^:private rest-after 6)


(defn- high?
  [c]
  (<= 0xD800 (int #?(:clj c :cljs (.charCodeAt c 0))) 0xDBFF))


(defn- low?
  [c]
  (<= 0xDC00 (int #?(:clj c :cljs (.charCodeAt c 0))) 0xDFFF))


(defn- start-of
  "The first n characters of a text, without half an emoji at the end."
  [text n]
  (let [n (min n (count text))]
    (subs text 0 (if (and (pos? n) (high? (nth text (dec n)))) (dec n) n))))


(defn- common-start
  [a b]
  (count (start-of a (count (take-while true? (map = a b))))))


(defn- common-end
  [a b]
  (let [n (count (take-while true? (map = (rseq (vec a)) (rseq (vec b)))))]
    (if (and (pos? n) (low? (nth a (- (count a) n)))) (dec n) n)))


(defn- typing
  [uid old new]
  (let [head (common-start old new)
        tail (common-end (subs old head) (subs new head))
        cut  (subs old head (- (count old) tail))
        put  (subs new head (- (count new) tail))
        cuts (quot (+ (count cut) (dec deleted-at-once)) deleted-at-once)]
    {:uid uid :head (subs old 0 head) :cut cut :put put :tail (subs old (- (count old) tail))
     :cuts cuts :length (+ cuts (count put) rest-after)}))


(defn- typed
  "The text and the place of the cursor, `n` into this typing."
  [{:keys [head cut put tail cuts]} n]
  (let [middle (if (< n cuts)
                 (start-of cut (- (count cut) (* n deleted-at-once)))
                 (start-of put (- n cuts)))]
    {:text (str head middle tail) :caret (+ (count head) (count middle))}))


(defn- moved
  "The first of the blocks in both versions that is in another place, or nil."
  [old new]
  (let [place (fn [lines] (map (juxt :uid :depth :key) lines))
        olds  (set (map :uid old))
        news  (set (map :uid new))]
    (some (fn [[a b]] (when (not= a b) (first b)))
          (map vector
               (place (filter (comp news :uid) old))
               (place (filter (comp olds :uid) new))))))


(defn change
  "What happens between two versions, given their lines. `:length` is how long it takes,
  about one for each letter."
  [old new]
  (let [before (into {} (map (juxt :uid :text)) old)
        after  (into {} (map (juxt :uid :text)) new)
        goes   (for [{:keys [uid text]} old :when (not (after uid))]
                 (assoc (typing uid text "") :gone? true))
        moves  (when-some [uid (moved old new)]
                 (let [text (before uid)]
                   [{:uid uid :head text :cut "" :put "" :tail "" :cuts 0 :length rest-after}]))
        writes (for [{:keys [uid text]} new :when (not= text (before uid))]
                 (typing uid (get before uid "") text))
        steps  (vec (concat goes moves writes))]
    {:old old :new new :before before :steps steps :length (transduce (map :length) + steps)}))


(defn moment
  "The page `n` into a change: its `:lines`, and the `:cursor` as `{:uid :caret}`, nil
  when nobody has written yet or the block is gone. From `:length` on this is the new
  version."
  [{:keys [old new before steps length]} n]
  (let [[done now at] (loop [done [] [step & more] steps n (int (min n length))]
                        (cond (nil? step)          [done nil 0]
                              (< n (:length step)) [done step n]
                              :else                (recur (conj done step) more (- n (:length step)))))
        gone   (into #{} (comp (filter :gone?) (map :uid)) done)
        texts  (cond-> (into {} (map (fn [{:keys [uid head put tail]}] [uid (str head put tail)])) done)
                 now (assoc (:uid now) (:text (typed now at))))
        last-step (or now (peek done))
        text   (fn [{:keys [uid] :as line}] (assoc line :text (or (texts uid) (before uid))))]
    {:lines  (cond
               (nil? now)   new
               (:gone? now) (into [] (comp (remove (comp gone :uid)) (map text)) old)
               :else        (into [] (comp (filter #(or (texts (:uid %)) (before (:uid %)))) (map text)) new))
     :cursor (when (and last-step (or now (not (:gone? last-step))))
               {:uid   (:uid last-step)
                :caret (:caret (typed last-step (if now at (:length last-step))))})}))


(defn document
  "The page with this uid and title in the form that the graph has for it, from its blocks
  as the API lists them, in the order that they are read."
  [{:keys [uid title]} blocks]
  (let [under (group-by :parent blocks)]
    (letfn [(held-by
              [uid]
              (let [{properties true children false} (group-by (comp some? :property) (under uid))]
                (cond-> {:block/uid uid}
                  children   (assoc :block/children (mapv block children))
                  properties (assoc :block/properties (into {} (map (juxt :property block)) properties)))))
            (block
              [{:keys [uid string open]}]
              (assoc (held-by uid) :block/string string :block/open? open))]
      (assoc (held-by uid) :page/title title))))
