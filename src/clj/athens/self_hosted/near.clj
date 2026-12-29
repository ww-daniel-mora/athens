(ns athens.self-hosted.near
  "The blocks around one or more centres, as one flat list: `blocks` is all of it. A page or
  a block with all that is under it is the same question, asked for a distance of 0.

  The space is made of trees. The first are those of the centres, in the order in which they
  are asked for. The others are the pages that are some links away from them, the nearest
  first, and those that are as far in the order of their uids."
  (:require
    [athens.common-db         :as common-db]
    [athens.self-hosted.links :as links]
    [clojure.string           :as str]
    [datascript.core          :as d])
  (:import
    (java.security
      MessageDigest)
    (java.util
      HexFormat)))


;; Places
;;
;; A place is where someone stopped reading, and what comes after it is what they have yet
;; to read. Others write meanwhile, and nothing that stays where it is may be missed:
;;
;; - When the block that was read last is moved, reading goes on where it was, and not
;;   where it is now.
;; - When all blocks beside it get new keys (ADR 12), where it was is where it is now.
;;
;; What tells one from the other are blocks that come later beside it: they keep their keys
;; when only that block is moved. A place has the same for each block above it.

;; A cursor goes into an address, so a place cannot be long. Uids are chosen by those who
;; make a block, and the key of a property is its name.
(def ^:private most-steps 20)
(def ^:private most-letters 8000)
(def ^:private longest-key 100)
(def ^:private longest-uid 200)


(def place-schema
  "`[distance depth top steps]`: the uid of the page or block at the top of its tree, and
  `[uid key later]` for the block and those above it, the lowest first. `later` has the
  `[uid key]` of some that come after it under the same block."
  (let [sorted-by-key [:tuple :string :string]]
    [:tuple nat-int? nat-int? :string
     [:vector {:max most-steps} [:tuple :string :string [:vector {:max 4} sorted-by-key]]]]))


(defn- parent-of
  [db e]
  (:db/id (common-db/child-of-or-property-of (d/entity db e))))


(defn- step
  "What sorts a block among those beside it, as a page shows them: properties by name, then
  children."
  [db e]
  (let [{:block/keys [property-of order]} (d/entity db e)]
    (if property-of
      (str "0" (common-db/property-key db e))
      (str "1" order))))


(defn- property-step?
  [key]
  (str/starts-with? key "0"))


(defn- path-to
  "The steps from `top` down to `e`, or nil when it is not in there."
  [db top e]
  (loop [e e path ()]
    (cond
      (= e top) (vec path)
      (nil? e)  nil
      :else     (recur (parent-of db e) (cons (step db e) path)))))


(defn- short-uid
  "The uid, or what stands for it when it is too long. That is longer than `longest-uid`."
  [uid]
  (if (<= (count uid) longest-uid)
    uid
    (str (subs uid 0 longest-uid) "-" (.formatHex (HexFormat/of) (.digest (MessageDigest/getInstance "SHA-256") (String/.getBytes uid "UTF-8"))))))


(defn- short-key
  [key]
  (subs key 0 (min longest-key (count key))))


(defn- uid-of
  [db e]
  (short-uid (common-db/v-by-ea db e :block/uid)))


(defn- held
  "The entity ids of what is right under a page or a block."
  [db e]
  (concat (map :e (d/datoms db :avet :block/property-of e))
          (map :v (d/datoms db :eavt e :block/children))))


(defn- later
  "The next three children after the one with this key, and the last one."
  [db parent key]
  (let [children (when-not (property-step? key)
                   (->> (d/datoms db :eavt parent :block/children)
                        (map (fn [{:keys [v]}] [(step db v) v]))
                        (filter #(pos? (compare (first %) key)))
                        sort))]
    (into [] (comp (distinct) (map (fn [[key e]] [(uid-of db e) (short-key key)])))
          (concat (take 3 children) (take-last 1 children)))))


(defn- short-enough
  "The first of the steps, and those after it that fit."
  [steps]
  (let [letters (reductions + (map (comp count pr-str) steps))]
    (into [] (comp (take-while (fn [[n letters]] (or (zero? n) (<= letters most-letters)))) (map peek))
          (map vector (range) letters steps))))


(defn place
  "The place of one of the `blocks`."
  [db {:keys [e top distance depth]}]
  [distance depth (uid-of db top)
   (short-enough (into []
                       (comp (take-while #(not= % top))
                             (take most-steps)
                             (map (fn [e]
                                    (let [key (step db e)]
                                      [(uid-of db e) (short-key key) (later db (parent-of db e) key)]))))
                       (iterate #(parent-of db %) e)))])


(defn- under-with-uid
  "The block right under `parent` that has this uid, or nil."
  [db parent uid]
  (if (< longest-uid (count uid))
    (first (filter #(= uid (uid-of db %)) (held db parent)))
    (when-some [e (:db/id (d/entity db [:block/uid uid]))]
      (when (= parent (parent-of db e)) e))))


(defn- step-now
  "Where one step of a place is now, under `parent`: `:key`, and `:e` when that is the block
  itself. Without it, reading goes on with what has that key or a later one."
  [db parent [uid key later]]
  (let [key-now #(some->> (under-with-uid db parent %) (step db))
        e       (under-with-uid db parent uid)
        now     (some->> e (step db))
        others  (keep (fn [[uid key]]
                        (when-some [now (key-now uid)]
                          {:key now :same? (= key (short-key now))}))
                      later)
        ;; The last child alone says little: all between that and the place can be missed.
        known?  (and (= others (sort-by :key others))
                     (< (min 1 (dec (count later))) (count others)))
        next-one (:key (first others))]
    (cond
      (and e (= key (short-key now)))
      {:key now :e e}

      ;; It was moved, removed or renamed. The others are where they were.
      (or (property-step? key) (empty? later) (some :same? others))
      {:key key}

      ;; All have new keys, and too much was moved or removed as well.
      (not known?)
      {:key ""}

      (and e (neg? (compare now next-one)))
      {:key now :e e}

      :else
      {:key next-one})))


(defn- place-now
  "`:depth` and `:path` of what was read last in the tree of `top`. When it is not there
  any more, those of the `:gap?` that it left, where another block can be now. To read
  something twice is better than to miss it, so without anything to go by that is the
  start of the tree."
  [db top [_ depth _ steps]]
  (let [highest (peek steps)
        ;; Of a block that is far down, a place does not have all the steps.
        parent  (if (= depth (count steps))
                  top
                  (some->> (when highest (d/entity db [:block/uid (first highest)])) :db/id (parent-of db)))
        path    (when parent (path-to db top parent))]
    (if-not path
      {:depth 0 :path []}
      (loop [parent parent, path path, steps (rseq steps)]
        (if-some [[step & steps] (seq steps)]
          (let [{:keys [key e]} (step-now db parent step)
                path            (conj path key)]
            (if e
              (recur e path steps)
              {:depth (+ (count path) (count steps)) :path path :gap? true}))
          {:depth (count path) :path path})))))


(defn- compare-paths
  "What a block holds comes after the block, and before what is beside the block."
  [a b]
  (or (first (remove zero? (map compare a b)))
      (compare (count a) (count b))))


(defn- under
  "What is right under a thing, which has `:e`, `:depth` and `:path`."
  [db {:keys [e depth path] :as thing}]
  (sort-by (comp peek :path)
           (for [held (held db e)]
             (assoc thing :e held :depth (inc depth) :path (conj path (step db held))))))


(defn- depth-first
  "All that is in a tree, as a page is read. From the start, or after a place, of which
  `place-now` says where it is."
  [db top may-hold? {after :path :keys [gap?] :as place}]
  (let [;; What the place is in is gone into and not given again. Of what is beside that,
        ;; only what comes later is left.
        still-to-come (fn [{:keys [path]} below]
                        (if-some [next (get after (count path))]
                          (let [in-gap? (and gap? (= (inc (count path)) (count after)))]
                            (for [{:keys [path] :as thing} below
                                  :let  [order (compare (peek path) next)]
                                  :when (not (neg? order))]
                              (assoc thing :on-the-way? (and (zero? order) (not in-gap?)))))
                          (map #(dissoc % :on-the-way?) below)))]
    ;; A loop, since a page can be deeper than the stack.
    ((fn step
       [todo]
       (lazy-seq
         (when-some [{:keys [on-the-way?] :as thing} (peek todo)]
           (let [below (when (may-hold? thing) (under db thing))
                 todo  (into (pop todo) (reverse (cond->> below on-the-way? (still-to-come thing))))]
             (if on-the-way?
               (step todo)
               (cons thing (step todo)))))))
     [(cond-> top place (assoc :on-the-way? true))])))


(defn- breadth-first
  "All that is in some trees that are as far away: first what is highest in them. After a
  place, which has the `:rank` of its tree, or from the start."
  [db tops may-hold? after]
  (let [before? (fn [{:keys [depth rank path]}]
                  (when after
                    (let [order (or (first (remove zero? [(compare depth (:depth after)) (compare rank (:rank after))]))
                                    (compare-paths path (:path after)))]
                      (or (neg? order) (and (zero? order) (not (:gap? after)))))))]
    (->> (iterate (fn [level] (mapcat #(under db %) (filter may-hold? level))) tops)
         (take-while seq)
         (apply concat)
         (drop-while before?))))


(defn blocks
  "Up to `n` blocks around the pages or blocks `centres`, a list of different entity ids of
  which none is under another, from the start or after a `place`. A block is
  `{:e .. :top .. :depth .. :distance ..}`: its entity id and that of the top of its tree,
  how many levels it is below that, and how many links that is from the nearest centre. A
  block that is a centre comes first in its tree, with a depth of 0. A page is no block.

  - `:distance`: how many links away the farthest are, 0 when left out.
  - `:depth`: how many levels to go down. All of them when left out.
  - `:order`: `:reading`, one tree after the other, each as it is read, or `:nearest`, for
    each distance the highest blocks of all trees first.
  - `:fits?`: says of an entity id whether to have that block. What it holds is asked for
    itself."
  [db centres {:keys [distance depth order fits?] :or {distance 0 order :reading fits? any?}} after n]
  (let [[after-distance _ after-uid] after
        centre?   (set centres)
        ;; `:rank` is the place of a tree among those that are as far away.
        top       (fn [distance rank e]
                    {:e e :top e :rank rank :distance distance :depth 0 :path []})
        tops-at   (fn [distance pages]
                    (if (zero? distance)
                      (map-indexed #(top 0 %1 %2) centres)
                      (sort-by :rank (map #(top distance (uid-of db %) %) pages))))
        place-now (fn [tops]
                    ;; Its tree can be gone. Then what comes after that is next. No centre
                    ;; is gone, as whoever asks names them each time.
                    (if-some [{:keys [e rank]} (first (filter #(= after-uid (uid-of db (:e %))) tops))]
                      (assoc (place-now db e after) :rank rank)
                      {:depth (second after) :rank (if (zero? after-distance) -1 after-uid) :path []}))
        ;; A page near a block can be the one that the block is on.
        may-hold? (fn [{:keys [e distance] thing-depth :depth}]
                    (and (or (nil? depth) (< thing-depth depth))
                         (or (zero? distance) (not (centre? e)))))
        read      (fn [[distance pages]]
                    (let [tops  (tops-at distance pages)
                          after (when (= distance after-distance) (place-now tops))]
                      (if (= order :nearest)
                        (breadth-first db tops may-hold? after)
                        ;; Not a transducer, which would read all of a tree for one block.
                        (mapcat (fn [{:keys [rank] :as top}]
                                  (depth-first db top may-hold? (when (= rank (:rank after)) after)))
                                (drop-while #(and after (neg? (compare (:rank %) (:rank after)))) tops)))))]
    (into []
          (comp (map-indexed vector)
                (drop-while (fn [[distance _]] (and after (< distance after-distance))))
                (mapcat read)
                (remove (fn [{:keys [e distance]}] (and (pos? distance) (centre? e))))
                (filter (fn [{:keys [e]}] (and (common-db/block? db e) (fits? e))))
                (take n)
                (map #(select-keys % [:e :top :depth :distance])))
          (links/near db centres distance))))
