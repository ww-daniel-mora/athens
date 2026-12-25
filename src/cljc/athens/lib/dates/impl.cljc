(ns athens.lib.dates.impl
  "How the dates brick works inside. Only `core` requires this namespace."
  (:require
    #?(:cljs ["@js-joda/locale" :refer [Locale]])
    #?(:cljs ["@js-joda/locale_en-us"])
    [cljc.java-time.local-date :as local-date]
    [clojure.string :as string]
    [tick.core :as t]))


(def us-locale
  #?(:clj java.util.Locale/US
     :cljs (.-US Locale)))


(def ^:private date-col-format (t/formatter "LLLL dd, yyyy h':'mma" us-locale))
(def ^:private short-format (t/formatter "MMM d, yyyy" us-locale))
(def ^:private us-format (t/formatter "MM-dd-yyyy" us-locale))
(def ^:private title-format (t/formatter "LLLL dd, yyyy" us-locale))


(defn today
  []
  (t/date))


(defn day-map
  [date offset]
  (when date
    (let [day (t/<<
                (-> date (t/at "00:00"))
                (t/new-duration offset :days))]
      {:uid   (t/format us-format day)
       :title (t/format title-format day)
       :inst  (t/inst day)})))


(defn timestamp-string
  [ts]
  (when ts
    (as-> (t/instant ts) x
      (t/date-time x)
      (t/format date-col-format x)
      (string/replace x #"AM" "am")
      (string/replace x #"PM" "pm"))))


(defn short-date-string
  [date]
  (when date
    (t/format short-format date)))


(defn uid-to-date
  [uid]
  (try
    (let [[m d y] (string/split uid #"-")
          rejoin (string/join "-" [y m d])]
      (t/date rejoin))
    (catch #?(:cljs :default
              :clj Exception) _ nil)))


(defn title-to-date
  [title]
  (try
    (local-date/parse title title-format)
    (catch #?(:cljs :default
              :clj Exception) _ nil)))


(defn daily-note?
  [uid]
  (boolean (uid-to-date uid)))
