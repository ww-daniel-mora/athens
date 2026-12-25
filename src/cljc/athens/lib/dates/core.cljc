(ns athens.lib.dates.core
  "Days, times, and the names of daily notes.

  A day is a map like
  `{:uid \"10-22-2021\" :title \"October 22, 2021\" :inst midnight}`.
  The graph stores a day by its `:uid`. People read its `:title`. The `:inst`
  is the start of that day in the time zone of this machine: a `Date` in the
  browser and a `java.util.Date` on the server.

  A date is a calendar date without a time, as `uid-to-date` and
  `title-to-date` return it. A timestamp is an instant: milliseconds, or any
  value that tick reads as an instant."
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
  "Returns a day.

  - No arguments: today.
  - `offset`: the day that many days before today.
  - `date` and `offset`: the day that many days before the date.

  A negative offset gives a later day. Returns nil when the date is nil."
  ([]
   (day-of (t/date) 0))
  ([offset]
   (day-of (t/date) offset))
  ([date offset]
   (day-of date offset)))


(defn timestamp-string
  "Returns a timestamp as text for a person, like `October 22, 2021 3:05pm`, in
  the time zone of this machine. Returns nil when the timestamp is nil."
  [ts]
  (when ts
    (as-> (t/instant ts) x
          (t/date-time x)
          (t/format date-col-format x)
          (string/replace x #"AM" "am")
          (string/replace x #"PM" "pm"))))


(defn short-date-string
  "Returns a date as short text, like \"Oct 22, 2021\". Returns nil when the date
  is nil."
  [date]
  (when date
    (t/format short-format date)))


(defn- written-back
  "The date that `read` makes of `text`, when writing that date out with
  `fmt` gives `text` back. Otherwise nil: `read` accepts more text than a day
  has, and rolls an impossible day onto a real one. Years are the four digits
  a day is written with, 0 to 9999; a longer year is not written the same on
  every platform."
  [text read fmt]
  (try
    (let [date (read text)]
      (when (and date
                 (<= 0 (t/int (t/year date)) 9999)
                 (= text (t/format fmt date)))
        date))
    (catch #?(:cljs :default
              :clj Exception) _ nil)))


(defn uid-to-date
  "Returns the date of a daily note, given its uid: \"10-22-2021\" is October 22,
  2021. Returns nil when the uid does not belong to a daily note."
  [uid]
  (written-back uid
                (fn [uid]
                  (let [[m d y] (string/split uid #"-")]
                    (t/date (string/join "-" [y m d]))))
                us-format))


(defn title-to-date
  "Returns the date of a daily note, given its title, like \"October 22, 2021\".
  Returns nil when the title does not belong to a daily note."
  [title]
  (written-back title #(local-date/parse % title-format) title-format))


(defn is-daily-note
  "Checks whether a uid belongs to a daily note."
  [uid]
  (boolean (uid-to-date uid)))
