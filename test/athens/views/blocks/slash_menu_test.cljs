(ns athens.views.blocks.slash-menu-test
  "What the commands of the slash menu write."
  (:require
    [athens.views.blocks.textarea-keydown :as textarea-keydown]
    [cljs.test                            :refer-macros [deftest is]]))


(deftest the-me-command
  (let [[[title _ write]] (textarea-keydown/filter-slash-options
                            {:auth/current-user {:user/display-name "Ada"}} "me (")]
    (is (= "Me (Ada)" title))
    (is (= "[[@Ada]]" (write)) "links to the page of the person, as a mention does")))
