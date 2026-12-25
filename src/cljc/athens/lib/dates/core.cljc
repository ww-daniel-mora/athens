(ns athens.lib.dates.core
  "Days and times, and the daily notes named after them.

  A day is {:uid \"10-22-2021\" :title \"October 22, 2021\" :inst <its midnight>}.
  :uid is how a day is stored and :title is how it is written. :inst is a
  Date: a JavaScript Date in the browser, a java.util.Date on the server.

  A date is a calendar date with no time, as uid-to-date and title-to-date
  give it. A timestamp is an instant: milliseconds, or anything tick reads.
  Timestamps are shown in the time zone of the machine running the code.

  This namespace is all that other code may use; `impl` can change at any time."
  (:require
    [athens.lib.dates.impl :as impl]))


(defn get-day
  "Today, or the day `offset` days before today, as {:uid :title :inst}.
  Given a date, the day `offset` days before that date. A negative offset is a
  day after. Nil when the date is nil."
  ([]
   (get-day 0))
  ([offset]
   (impl/day-map (impl/today) offset))
  ([date offset]
   (impl/day-map date offset)))


(defn timestamp-string
  "How a timestamp reads to a person, like \"October 22, 2021 3:05pm\".
  Nil when there is no timestamp."
  [ts]
  (impl/timestamp-string ts))


(defn short-date-string
  "A date in short form, like \"Oct 22, 2021\". Nil when there is no date."
  [date]
  (impl/short-date-string date))


(defn uid-to-date
  "The date a daily note's uid stands for, like \"10-22-2021\" for October 22,
  2021. Nil when the uid is not a daily note's."
  [uid]
  (impl/uid-to-date uid))


(defn title-to-date
  "The date a daily note's title stands for, like \"October 22, 2021\". Nil
  when the title is not a daily note's."
  [title]
  (impl/title-to-date title))


(defn is-daily-note
  "Whether a uid is a daily note's: whether uid-to-date finds a date for it."
  [uid]
  (impl/daily-note? uid))
