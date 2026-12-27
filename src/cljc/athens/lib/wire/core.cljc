(ns athens.lib.wire.core
  "The names that the API uses, made from those in the code and back.

  In the code a user's name is `:user/display-name`. The API is for any language, so
  there it is `displayName`: no namespace, no `?`, and capitals for the dashes.
  Strings are left alone, also as keys, because they are what people wrote."
  (:require
    [clojure.string :as string]))


(defn- camel
  [k]
  (let [[word & words] (string/split (string/replace (name k) #"\?$" "") #"-")]
    (keyword (apply str word (map string/capitalize words)))))


(defn- kebab
  [k]
  (keyword (string/lower-case (string/replace (name k) #"([a-z0-9])([A-Z])" "$1-$2"))))


(defn- rename
  [name-of value x]
  (letfn [(walk
            [x]
            (cond
              (map? x)        (into {} (map (fn [[k v]] [(if (keyword? k) (name-of k) k) (walk v)])) x)
              (sequential? x) (mapv walk x)
              (set? x)        (mapv walk x)
              :else           (value x)))]
    (walk x)))


(defn public
  "Returns data of the code as the API shows it. Keywords that are values become
  strings, like `\"admin\"`."
  [data]
  (rename camel #(if (keyword? %) (subs (str %) 1) %) data))


(defn internal
  "Returns data from the API with names for the code, like `:display-name`. With a
  `namespace`, the names of the outermost maps get it: `:user/display-name`."
  ([data]
   (rename kebab identity data))
  ([namespace data]
   (let [qualify (fn [m] (into {} (map (fn [[k v]] [(if (keyword? k) (keyword namespace (name k)) k) v])) m))
         data    (internal data)]
     (if (map? data) (qualify data) (mapv qualify data)))))
