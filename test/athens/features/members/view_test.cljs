(ns athens.features.members.view-test
  "What the card of members and invites draws and sends."
  (:require
    [athens.card-stage            :as stage]
    [athens.features.members.view :as view]
    [cljs.test                    :refer-macros [async deftest is testing]]))


(def ^:private users
  [{:user/uid "u-ada9" :user/display-name "Ada" :user/email "ada@athens.test" :user/role :admin :user/status :active}
   {:user/uid "u-bo7" :user/email "bo@athens.test" :user/role :member :user/status :active}
   {:user/uid "u-cy5" :user/display-name "Cy" :user/email "cy@athens.test" :user/role :member :user/status :revoked}])


(def ^:private later "2999-01-01T00:00:00Z")
(def ^:private past "2001-01-01T00:00:00Z")


(def ^:private invites
  [{:invite/uid "i-1" :invite/graph-name "Book club" :invite/kind :link :invite/role :member :invite/expires-at later}
   {:invite/uid "i-2" :invite/kind :email :invite/graph-name "Athens" :invite/email "dee@athens.test" :invite/role :admin
    :invite/email-delivery-status :sent :invite/expires-at past}
   {:invite/uid "i-3" :invite/kind :email :invite/graph-name "Athens" :invite/email "eve@athens.test" :invite/role :member
    :invite/consumed-at past :invite/expires-at later}])


(defn- selects
  [el label]
  (first (stage/all el (str "select[aria-label='" label "']"))))


(deftest the-card
  (async done
         (stage/stage
           (stage/signed-in) [] done
           (fn []
             (stage/drawn
               [view/card nil]
               (fn [el]
                 (testing "asks for the accounts and the invites when it appears"
                   (is (= [[:get "/admin/users" nil] [:get "/admin/invites" nil]] (stage/request))))
                 (testing "reads what the server sends"
                   (let [[users invites] (map :read @stage/asked)]
                     (is (= {:user/uid "u1" :user/role :admin} (users {:uid "u1" :role "admin"})))
                     (is (= {:invite/kind :email :invite/role :member :invite/email-delivery-status :sent}
                            (invites {:kind "email" :role "member" :emailDeliveryStatus "sent"})))))
                 (-> (stage/answer! "/admin/users" users)
                     (.then #(stage/answer! "/admin/invites" invites))
                     (.then (fn []
                              (testing "says how many there are"
                                (is (re-find #"3 members" (stage/text el))))
                              (testing "names each account, and you"
                                (is (re-find #"Ada \(you\)active" (stage/text el)))
                                (is (re-find #"bo@athens.testactive" (stage/text el)))
                                (is (re-find #"Cyrevoked" (stage/text el))))
                              (testing "offers no change of your own account or of a revoked one"
                                (is (= [true false true]
                                       (mapv #(.-disabled (selects el (str "Role for " %))) ["Ada" "bo@athens.test" "Cy"]))))
                              (testing "shows each invite with what became of it"
                                (is (re-find #"Unbound linkto Book clublinkmemberpending" (stage/text el)))
                                (is (re-find #"dee@athens.testto Athensemailadminexpiredsent" (stage/text el)))
                                (is (re-find #"eve@athens.testto Athensemailmemberconsumed" (stage/text el))))
                              (testing "offers to revoke and resend where that does something"
                                ;; One account, then the pending and the expired invite.
                                (is (= 3 (count (stage/named el "button" "Revoke"))))
                                (is (= 1 (count (stage/named el "button" "Resend")))))
                              (reset! stage/asked [])
                              (stage/set!* (selects el "Role for bo@athens.test") "admin")))
                     (.then #(stage/click! el "Revoke" 0))
                     (.then #(stage/click! el "Revoke" 1))
                     (.then #(stage/click! el "Revoke" 2))
                     (.then #(stage/click! el "Resend"))
                     (.then (fn []
                              (testing "sends each change"
                                (is (= [[:patch "/users/u-bo7" {:role "admin"}]
                                        [:delete "/users/u-bo7" nil]
                                        [:delete "/admin/invites/i-1" nil]
                                        [:delete "/admin/invites/i-2" nil]
                                        [:post "/admin/invites/i-2/resend" nil]]
                                       (stage/request))))
                              (reset! stage/asked [])))
                     (.then #(stage/click! el "Revoke" 0))
                     (.then #(stage/answer! "/users/u-bo7" nil))
                     (.then (fn []
                              (testing "asks for the accounts again after a change of one"
                                (is (= [[:delete "/users/u-bo7" nil] [:get "/admin/users" nil]] (stage/request))))
                              (reset! stage/asked [])
                              (stage/click! el "Revoke" 1)))
                     (.then #(stage/answer! "/admin/invites/i-1" nil))
                     (.then (fn []
                              (testing "asks for the invites again after a change of one"
                                (is (= [[:delete "/admin/invites/i-1" nil] [:get "/admin/invites" nil]] (stage/request))))
                              (stage/click! el "Revoke" 0)))
                     (.then #(stage/refuse! "/users/u-bo7" "Not that one."))
                     (.then (fn []
                              (testing "says why the server refused"
                                (is (stage/own? "Not that one." "members"))
                                (is (re-find #"Not that one\." (stage/text el))))))
                     (.then #(stage/click! el "Revoke" 1))
                     (.then #(testing "takes the message away at the next change"
                               (is (not (re-find #"Not that one" (stage/text el))))))
                     (.then #(stage/refuse! "/admin/invites" nil))
                     (.then #(testing "says so when the server gives no reason"
                               (is (re-find #"Something went wrong\." (stage/text el))))))))))))


(deftest where-to-invite
  (async done
         (stage/stage
           (stage/signed-in) [] done
           (fn []
             (let [went (atom 0)
                   draw (fn [graph f] (stage/drawn [view/card {:graph graph :on-invite #(swap! went inc)}] f))]
               (-> (draw {:name "Book club" :role :owner}
                         (fn [el]
                           (testing "makes no invite here, where no graph is meant"
                             (is (empty? (stage/named el "button" "Invite"))))
                           (-> (stage/click! el "Invite someone to Book club")
                               (.then #(testing "leads to the people of the open graph"
                                         (is (= 1 @went))
                                         (is (not-any? #{:post} (map first (stage/request)))))))))
                   (.then (fn []
                            (js/Promise.all
                              (for [graph [{:name "Book club" :role :member} nil]]
                                (draw graph
                                      (fn [el]
                                        (testing "offers nothing where you cannot invite"
                                          (is (empty? (filter #(re-find #"Invite" (stage/text %)) (stage/all el "button"))))
                                          (is (re-find #"open a graph that you own" (stage/text el))))
                                        (js/Promise.resolve)))))))))))))


(deftest an-admin-through-a-group
  (async done
         (stage/stage
           (stage/signed-in) [] done
           (fn []
             (stage/drawn
               [view/card nil]
               (fn [el]
                 (-> (stage/answer! "/admin/users"
                                    [{:user/uid "u-di3" :user/display-name "Di" :user/email "di@athens.test" :user/role :admin
                                      :user/status :active :user/admin-by-group true}])
                     (.then (fn []
                              (is (re-find #"Diadmin through a group" (stage/text el)))
                              (is (true? (.-disabled (selects el "Role for Di"))))
                              (is (= 1 (count (stage/named el "button" "Revoke")))))))))))))
