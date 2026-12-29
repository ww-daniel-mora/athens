(ns athens.lib.problem.core
  "The answer for an error, in the form of RFC 9457 (docs/adr/0004).

  An answer is a response: `{:status status, :body body}`. The body has at least
  these fields:

  - `:type` is `urn:athens:problem:` and the kind, like
    `urn:athens:problem:not-found`. It is for programs and is not an address to open.
  - `:title` is the kind in words, like `Not found`.
  - `:status` is the status of the response.
  - `:detail` says what went wrong this time, for people.

  A caller may add fields to the body. `:errors` says what is wrong with a
  request, by field, in any form."
  (:require
    [clojure.string :as str]))


(def fields
  "The fields of the body of an answer, as a map schema for `malli.core`. It is data
  only. `:errors` is optional. A body with other fields fits too, and a schema
  that names them adds them to this one."
  [:map
   [:type {:description "Which problem this is, like `urn:athens:problem:not-found`. For programs."} :string]
   [:title {:description "The same in words."} :string]
   [:status :int]
   [:detail {:description "What went wrong this time. For people."} :string]
   [:errors {:optional    true
             :description "For a request that does not have the right form: what is wrong, by field."}
    :any]])


(defn detail
  "Returns the text for people of the answer `response`. When the answer has none, as
  when the server does not answer at all, it returns `Something went wrong.`"
  [response]
  (or (:detail (:body response)) "Something went wrong."))


(defn problem
  "Returns the answer for an error. `kind` is a keyword for programs, like
  `:conflict`. `detail` is a text for people."
  [status kind detail]
  {:status status
   :body   {:type   (str "urn:athens:problem:" (name kind))
            :title  (-> kind name (str/replace #"-" " ") str/capitalize)
            :status status
            :detail detail}})


(defn not-found
  "Returns the answer of kind `:not-found`, with status 404."
  [detail]
  (problem 404 :not-found detail))


(defn validation-failed
  "Returns the answer of kind `:validation-failed`, with status 400."
  [detail]
  (problem 400 :validation-failed detail))


(defn unauthorized
  "Returns the answer of kind `:unauthorized`, with status 401."
  [detail]
  (problem 401 :unauthorized detail))


(defn forbidden
  "Returns the answer of kind `:forbidden`, with status 403."
  [detail]
  (problem 403 :forbidden detail))
