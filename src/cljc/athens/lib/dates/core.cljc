(ns athens.lib.dates.core
  "Days and times, and the daily notes named after them.

  A day is {:uid \"10-22-2021\" :title \"October 22, 2021\" :inst <its midnight>}.
  :uid is how a day is stored and :title is how it is written. :inst is a
  Date: a JavaScript Date in the browser, a java.util.Date on the server. It is
  midnight at the start of that day in this machine's time zone.

  A date is a calendar date with no time, as uid-to-date and title-to-date
  give it. A timestamp is an instant: milliseconds, or anything tick reads.
  Timestamps are shown in this machine's time zone too.

  This namespace is all that other code may use."
  (:require
    #?(:cljs ["@js-joda/locale" :refer [Locale]])
    #?(:cljs ["@js-joda/locale_en-us"])
    [cljc.java-time.local-date :as local-date]
    [clojure.string :as string]
    [tick.core :as t]))


(def ^:private us-locale
  #?(:clj java.util.Locale/US
     :cljs (.-US Locale)))


(def ^:private date-col-format (t/formatter "LLLL dd, yyyy h':'mma" us-locale))
(def ^:private short-format (t/formatter "MMM d, yyyy" us-locale))
(def ^:private us-format (t/formatter "MM-dd-yyyy" us-locale))
(def ^:private title-format (t/formatter "LLLL dd, yyyy" us-locale))


(defn- day-of
  [date offset]
  (when date
    (let [day (t/<<
                (-> date (t/at "00:00"))
                (t/new-duration offset :days))]
      {:uid   (t/format us-format day)
       :title (t/format title-format day)
       :inst  (t/inst day)})))


(defn get-day
  "Today, or the day `offset` days before today, as {:uid :title :inst}.
  Given a date, the day `offset` days before that date. A negative offset is a
  day after. Nil when the date is nil."
  ([]
   (day-of (t/date) 0))
  ([offset]
   (day-of (t/date) offset))
  ([date offset]
   (day-of date offset)))


(defn timestamp-string
  "How a timestamp reads to a person, like \"October 22, 2021 3:05pm\".
  Nil when there is no timestamp."
  [ts]
  (when ts
    (as-> (t/instant ts) x
          (t/date-time x)
          (t/format date-col-format x)
          (string/replace x #"AM" "am")
          (string/replace x #"PM" "pm"))))


(defn short-date-string
  "A date in short form, like \"Oct 22, 2021\". Nil when there is no date."
  [date]
  (when date
    (t/format short-format date)))


(defn uid-to-date
  "The date a daily note's uid stands for, like \"10-22-2021\" for October 22,
  2021. Nil when the uid is not a daily note's."
  [uid]
  (try
    (let [[m d y] (string/split uid #"-")
          rejoin  (string/join "-" [y m d])]
      (t/date rejoin))
    (catch #?(:cljs :default
              :clj Exception) _ nil)))


(defn title-to-date
  "The date a daily note's title stands for, like \"October 22, 2021\". Nil
  when the title is not a daily note's."
  [title]
  (try
    (local-date/parse title title-format)
    (catch #?(:cljs :default
              :clj Exception) _ nil)))


(defn is-daily-note
  "Whether a uid is a daily note's: whether uid-to-date finds a date for it."
  [uid]
  (boolean (uid-to-date uid)))
