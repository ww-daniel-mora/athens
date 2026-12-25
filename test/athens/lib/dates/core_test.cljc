(ns athens.lib.dates.core-test
  "What the dates brick promises. Uses only its front door, core."
  (:require
    [athens.lib.dates.core :as dates]
    [clojure.string :as string]
    [clojure.test :as t]
    [tick.core :as tick]))


;; varies depending on timezone
(defn strip-inst
  [x]
  (dissoc x :inst))


(defn- instant-of
  "The instant of a wall-clock time, in this machine's time zone. Expected
  timestamps are built this way, so they hold wherever the tests run."
  [date time]
  (tick/inst (tick/at (tick/date date) (tick/time time))))


(defn- millis
  [inst]
  (.getTime inst))


(t/deftest a-day
  (t/testing "is today when given no offset"
    (let [[y m d] (string/split (str (tick/date)) #"-")]
      (t/is (= (str m "-" d "-" y)
               (:uid (dates/get-day))))))
  (t/testing "is the day offset days before a date"
    (t/is (= {:uid "10-21-2021" :title "October 21, 2021"}
             (strip-inst (dates/get-day (tick/date "2021-10-22") 1)))))
  (t/testing "with an offset and no date is the offset from today"
    (t/is (= (:uid (dates/get-day (tick/date) 1))
             (:uid (dates/get-day 1)))))
  (t/testing "a negative offset is a day after, across a month's end"
    (t/is (= {:uid "11-01-2021" :title "November 01, 2021"}
             (strip-inst (dates/get-day (tick/date "2021-10-31") -1)))))
  (t/testing "has the instant of its midnight"
    (t/is (= (millis (instant-of "2021-10-22" "00:00"))
             (millis (:inst (dates/get-day (tick/date "2021-10-22") 0))))))
  (t/testing "has the instant of the midnight of the day it names, for an offset"
    (t/is (= (millis (instant-of "2021-10-20" "00:00"))
             (millis (:inst (dates/get-day (tick/date "2021-10-22") 2))))))
  (t/testing "is nil when there is no date"
    (t/is (nil? (dates/get-day nil 0)))
    (t/is (nil? (dates/get-day nil -1)))))


(t/deftest a-timestamp
  (t/testing "reads as a day and a time in this machine's time zone"
    (t/is (= "October 22, 2021 3:05pm"
             (dates/timestamp-string (millis (instant-of "2021-10-22" "15:05"))))))
  (t/testing "reads midnight as 12:00am"
    (t/is (= "October 22, 2021 12:00am"
             (dates/timestamp-string (millis (instant-of "2021-10-22" "00:00"))))))
  (t/testing "reads the 2nd of a month with a padded day"
    (t/is (= "October 02, 2021 3:05pm"
             (dates/timestamp-string (millis (instant-of "2021-10-02" "15:05"))))))
  (t/testing "is nil when there is no timestamp"
    (t/is (nil? (dates/timestamp-string nil)))))


(t/deftest a-short-date
  (t/testing "reads as a short month, day and year"
    (t/is (= "Oct 22, 2021" (dates/short-date-string (tick/date "2021-10-22")))))
  (t/testing "has no leading zero on the day"
    (t/is (= "Oct 2, 2021" (dates/short-date-string (tick/date "2021-10-02")))))
  (t/testing "is nil when there is no date"
    (t/is (nil? (dates/short-date-string nil)))))


(t/deftest uid-to-date
  (t/testing "is the date a daily note's uid stands for"
    (t/is (= (-> "10-22-2021" dates/uid-to-date (dates/get-day 0) strip-inst)
             {:uid "10-22-2021" :title "October 22, 2021"}))
    (t/is (= "2021-10-22" (str (dates/uid-to-date "10-22-2021")))))
  (t/testing "is nil when the uid is not a daily note's"
    (t/is (nil? (dates/uid-to-date "bork"))))
  (t/testing "is nil for a title, which is not a uid"
    (t/is (nil? (dates/uid-to-date "October 22, 2021"))))
  (t/testing "is nil when text follows the year"
    (t/is (nil? (dates/uid-to-date "10-22-2021-extra"))))
  (t/testing "is nil for a year too large to write back"
    (t/is (nil? (dates/uid-to-date "10-22-+999999999"))))
  (t/testing "is nil when there is no uid"
    (t/is (nil? (dates/uid-to-date nil)))))


(t/deftest title-to-date
  (t/testing "is the date a daily note's title stands for"
    (t/is (= (-> "October 22, 2021" dates/title-to-date (dates/get-day 0) strip-inst)
             {:uid "10-22-2021" :title "October 22, 2021"}))
    (t/is (= "2021-10-22" (str (dates/title-to-date "October 22, 2021")))))
  (t/testing "is nil when the title is not a daily note's"
    (t/is (nil? (dates/title-to-date "bork"))))
  (t/testing "is nil for a uid, which is not a title"
    (t/is (nil? (dates/title-to-date "10-22-2021"))))
  (t/testing "is nil for a day that does not exist"
    (t/is (nil? (dates/title-to-date "February 30, 2021")))
    (t/is (nil? (dates/title-to-date "February 29, 2021"))))
  (t/testing "is the 29th of February in a leap year"
    (t/is (= "2020-02-29" (str (dates/title-to-date "February 29, 2020")))))
  (t/testing "is nil for a year too large to write back"
    (t/is (nil? (dates/title-to-date "October 22, +999999999")))))


(t/deftest is-daily-note
  (t/testing "is true for a uid that stands for a date"
    (t/is (dates/is-daily-note "01-01-1990"))
    (t/is (dates/is-daily-note "10-22-2021")))
  (t/testing "is false for anything else"
    (t/is (not (dates/is-daily-note "1-1-2021")))
    (t/is (not (dates/is-daily-note "bork bork")))
    (t/is (not (dates/is-daily-note "10-22-2021-extra"))))
  (t/testing "is false when there is no uid"
    (t/is (false? (dates/is-daily-note nil)))))
