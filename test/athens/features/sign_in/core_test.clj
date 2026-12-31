(ns athens.features.sign-in.core-test
  (:require
    [athens.features.accounts.core                :as accounts]
    [athens.features.api-tokens.core              :as api-tokens]
    [athens.features.connected-agents.core :as connected-agents]
    [athens.features.membership.core              :as membership]
    [athens.features.sign-in.core                 :as sign-in]
    [athens.lib.secrets.core                      :as secrets]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.test                                 :refer [deftest is testing]]
    [next.jdbc                                    :as jdbc])
  (:import
    (java.time
      Instant)))


(def ^:private right "correct horse battery staple")


(defn- with-clock
  "Runs `f` with a clock that stands still until `f` moves it with the function it gets."
  [f]
  (let [clock (atom (Instant/parse "2030-01-01T00:00:00Z"))]
    (with-redefs-fn {#'sign-in/now (fn [] @clock)}
      #(f (fn [seconds] (swap! clock (fn [^Instant at] (.plusSeconds at seconds))))))))


(defn- app
  "A browser's requests against `with-sessions`. The handler answers with the session it
  got as its body, and with the `:answer` of the request as the rest."
  [store]
  (sign-in/with-sessions (fn [{:keys [session answer]}]
                           (merge {:status 200 :body session} answer))
                         store))


(defn- cookie
  [response]
  (first (get-in response [:headers "Set-Cookie"])))


(defn- token
  [response]
  (second (re-find #"ring-session=([^;]+)" (cookie response))))


(defn- ask
  [handler token & [answer headers]]
  (handler {:request-method :get :uri "/" :scheme :http
            :headers (cond-> (or headers {}) token (assoc "cookie" (str "ring-session=" token)))
            :answer answer}))


(defn- sessions
  [store]
  (jdbc/execute! (:datasource store) ["SELECT * FROM sessions"]))


(deftest keeping-people-signed-in
  (helpers/with-store
    (fn [store]
      (with-clock
        (fn [pass!]
          (let [made  (ask (app store) nil {:session {:user/uid "uid-a" :other "kept"}})
                t     (token made)
                day   86400]
            (testing "gives the browser a cookie that scripts and other sites cannot use, for 30 days"
              (is (re-find #"; HttpOnly" (cookie made)))
              (is (re-find #"; SameSite=Lax" (cookie made)))
              (is (re-find #"; Max-Age=2592000" (cookie made)))
              (is (not (re-find #"; Secure" (cookie made)))))
            (testing "marks the cookie Secure when the browser used HTTPS"
              (is (re-find #"; Secure" (cookie (ask (app store) nil {:session {:a 1}} {"x-forwarded-proto" "https"})))))
            (testing "stores the hash of the token, never the token"
              (is (some #{(secrets/hash-token t)} (map :sessions/token_hash (sessions store))))
              (is (not (re-find (re-pattern t) (pr-str (sessions store))))))
            (testing "keeps the session when the server restarts"
              (is (= {:user/uid "uid-a" :other "kept"} (:body (ask (app store) t)))))
            (testing "saves a change under the same token"
              (pass! (* 20 day))
              (is (nil? (cookie (ask (app store) t {:session {:user/uid "uid-b"}}))))
              (is (= {:user/uid "uid-b"} (:body (ask (app store) t)))))
            (testing "ends it 30 days after it was made, also when it was changed"
              (pass! (- (* 10 day) 1))
              (is (= {:user/uid "uid-b"} (:body (ask (app store) t))))
              (pass! 2)
              (is (empty? (:body (ask (app store) t)))))
            (testing "takes out sessions that have ended when it makes one"
              (pass! (* 31 day))
              (ask (app store) nil {:session {:user/uid "uid-e"}})
              (is (= 1 (count (sessions store)))))
            (testing "ends a session for a response without one"
              (let [t2 (token (ask (app store) nil {:session {:user/uid "uid-d"}}))]
                (ask (app store) t2 {:session nil})
                (is (empty? (:body (ask (app store) t2))))))
            (testing "makes none for who has none to keep"
              (let [before (count (sessions store))]
                (is (nil? (cookie (ask (app store) nil))))
                (is (empty? (:body (ask (app store) "unknown"))))
                (is (empty? (:body (ask (app store) ""))))
                (is (= before (count (sessions store))))))))))))


(deftest telling-whether-the-browser-used-https
  (testing "from the scheme"
    (is (sign-in/https? {:scheme :https :headers {}}))
    (is (not (sign-in/https? {:scheme :http :headers {}}))))
  (testing "or from the first value of x-forwarded-proto"
    (doseq [value ["https" "https,http" " https, https" "HTTPS"]]
      (is (sign-in/https? {:scheme :http :headers {"x-forwarded-proto" value}}) value))
    (doseq [value ["http" "http, https" "httpsx" ""]]
      (is (not (sign-in/https? {:scheme :http :headers {"x-forwarded-proto" value}})) value))))


(deftest starting-a-session
  (helpers/with-store
    (fn [store]
      (let [admin (helpers/bootstrap-admin! store)
            old   (token (ask (app store) nil {:session {:user/uid "someone" :left "over"}}))
            made  (ask (app store) old {:session (sign-in/start admin)})]
        (testing "holds the uid of the account and nothing of before"
          (is (= {:user/uid (:user/uid admin)} (sign-in/start admin)))
          (is (= {:user/uid (:user/uid admin)} (:body (ask (app store) (token made))))))
        (testing "can end after some days"
          (with-clock
            (fn [pass!]
              (let [session (sign-in/start admin 7)]
                (is (:recreate (meta session)))
                (pass! (dec (* 7 86400)))
                (is (= admin (sign-in/signed-in store session)))
                (is (= admin (sign-in/caller store nil {:headers {} :session session})))
                (pass! 1)
                (is (nil? (sign-in/signed-in store session)))
                (is (nil? (sign-in/caller store nil {:headers {} :session session})))
                (is (= admin (sign-in/signed-in store (sign-in/start admin))))))))
        (testing "gives a new token, and the old one is worth nothing"
          (is (not= old (token made)))
          (is (empty? (:body (ask (app store) old))))
          (is (= 1 (count (sessions store)))))))))


(deftest asking-who-is-signed-in
  (helpers/with-store
    (fn [store]
      (let [admin (helpers/bootstrap-admin! store)
            other (helpers/insert-account! store {:uid "uid-other" :email "other@example.com" :display-name "Other"})]
        (testing "is the account of the session"
          (is (= other (sign-in/signed-in store {:user/uid "uid-other"}))))
        (testing "is nil when nobody signed in, or for an account that is unknown"
          (is (nil? (sign-in/signed-in store nil)))
          (is (nil? (sign-in/signed-in store {})))
          (is (nil? (sign-in/signed-in store {:user/uid "unknown"}))))
        (testing "is nil at once for an account that was taken away"
          (membership/remove! store (:user/uid admin) "uid-other")
          (is (nil? (sign-in/signed-in store {:user/uid "uid-other"}))))))))


(deftest the-token-of-a-request
  (testing "is the one in the header, also when it does not work"
    (is (= "abc" (sign-in/bearer-token {:headers {"authorization" "Bearer abc"}})))
    (is (= "" (sign-in/bearer-token {:headers {"authorization" "Bearer "}}))))
  (testing "is nil without that header"
    (is (nil? (sign-in/bearer-token {:headers {}})))
    (is (nil? (sign-in/bearer-token {:headers {"authorization" "Basic abc"}})))))


(deftest asking-who-sent-a-request
  (helpers/with-store
    (fn [store]
      (let [admin    (helpers/bootstrap-admin! store)
            uid      (:user/uid admin)
            member   (helpers/insert-account! store {:uid "uid-member" :email "member@example.com" :display-name "Member"})
            session  {:user/uid "uid-member"}
            made     (api-tokens/make! store uid {:access :read})
            _        (accounts/connect! store "uid-member" {:issuer "https://idp.example.com" :subject "subject-1"})
            member   (accounts/active store (:user/uid member))
            provider {"jwt-1" {:issuer "https://idp.example.com" :subject "subject-1" :access :write :client "c-1"}
                      "jwt-2" {:issuer "https://idp.example.com" :subject "subject-2" :access :write}}
            request  (fn [authorization]
                       {:headers (if authorization {"authorization" authorization} {}) :session session})
            who      (fn [authorization] (sign-in/caller store provider (request authorization)))]
        (testing "is the account of the session when there is no token, with no access of its own"
          (is (= member (who nil)))
          (is (not (contains? (who nil) :token/access))))
        (testing "also with another kind of Authorization"
          (is (= member (who "Basic dXNlcjpwYXNz")))
          (is (= member (who "bearer jwt-1"))))
        (testing "is nil without a session or a token"
          (is (nil? (sign-in/caller store provider {:headers {}}))))
        (testing "is the account of a token, with what the token may do"
          (is (= (assoc admin :token/access :read) (who (str "Bearer " (:token/value made))))))
        (testing "is the connected account for a token of the provider"
          (is (= (assoc member :token/access :write) (who "Bearer jwt-1"))))
        (testing "notes the agent that has such a token, with the name that it gives"
          (doseq [[header shown] {nil nil, "Cl%C3%A4ude%20%2B" "Cläude +", "100%" "Cläude +"}]
            (sign-in/caller store provider (cond-> (request "Bearer jwt-1") header (assoc-in [:headers "agent-name"] header)))
            (is (= [["c-1" shown :write]]
                   (map (juxt :agent/client :agent/name :agent/access) (connected-agents/mine store (:user/uid member)))))))
        (testing "is nil for a token that does not work, never the account of the session"
          (doseq [bad ["Bearer nonsense" "Bearer " "Bearer jwt-2"]]
            (is (nil? (who bad)) bad))
          (is (nil? (sign-in/caller store nil (request "Bearer jwt-1"))))
          (api-tokens/revoke! store uid (:token/uid made))
          (is (nil? (who (str "Bearer " (:token/value made))))))))))


(defn- answer
  [limit store email password]
  (let [{:keys [account refused]} (sign-in/try-password limit store email password)]
    (or refused (:user/email account))))


(deftest trying-a-password
  (helpers/with-store
    (fn [store]
      (helpers/bootstrap-admin! store)
      (helpers/insert-account! store {:uid "uid-other" :email "other@example.com" :display-name "Other"})
      (with-clock
        (fn [pass!]
          (let [limit (sign-in/password-limit)
                try!  #(answer limit store %1 %2)
                wrong (fn [n email] (vec (repeatedly n #(try! email "a wrong password"))))]
            (testing "answers with the account for the right one, and says when it is wrong"
              (is (= "admin@example.com" (try! "admin@example.com" right)))
              (is (= :wrong-password (try! "admin@example.com" "a wrong password")))
              (is (= :wrong-password (try! "nobody@example.com" right))))
            (testing "gives all ten tries again after the right one"
              (wrong 8 "admin@example.com")
              (is (= "admin@example.com" (try! "admin@example.com" right)))
              (is (= (repeat 10 :wrong-password) (wrong 10 "admin@example.com"))))
            (testing "allows no eleventh try, also with the right password"
              (is (= :limited (try! "admin@example.com" right))))
            (testing "does not look at the password then"
              (let [looked (atom 0)]
                (with-redefs [accounts/of-password (fn [& _] (swap! looked inc) nil)]
                  (try! "admin@example.com" right))
                (is (zero? @looked))))
            (testing "counts case and spaces at the ends of the address as the same"
              (is (= :limited (try! "  ADMIN@Example.com " right))))
            (testing "limits that address only"
              (is (= "other@example.com" (try! "other@example.com" "test-only-password"))))
            (testing "gives one more try every 30 seconds"
              (pass! 29)
              (is (= :limited (try! "admin@example.com" "a wrong password")))
              (pass! 1)
              (is (= [:wrong-password :limited] (wrong 2 "admin@example.com")))
              (pass! 60)
              (is (= [:wrong-password :wrong-password :limited] (wrong 3 "admin@example.com"))))
            (testing "is a limit of its own for each server"
              (is (= "admin@example.com" (answer (sign-in/password-limit) store "admin@example.com" right))))))))))


(deftest the-setup-token
  (testing "is the one of the configuration"
    (is (sign-in/setup-token? "pinned-secret" "pinned-secret"))
    (is (sign-in/setup-token? "pinned-secret" " pinned-secret\n"))
    (is (not (sign-in/setup-token? "pinned-secret" "pinned")))
    (is (not (sign-in/setup-token? "pinned-secret" sign-in/process-setup-token))))
  (testing "or else the random one of this process"
    (is (sign-in/setup-token? nil (str sign-in/process-setup-token "\n")))
    (is (re-matches #"[0-9a-f]{8}-[0-9a-f-]{27}" sign-in/process-setup-token))
    (is (not (sign-in/setup-token? nil "pinned-secret"))))
  (testing "is never nothing"
    (doseq [configured [nil "pinned-secret"]
            given      [nil "" "  "]]
      (is (not (sign-in/setup-token? configured given)) (pr-str configured given)))))


(deftest ending-every-session-of-an-account
  (helpers/with-store
    (fn [store]
      (let [handler (app store)
            start!  #(token (ask handler nil {:session (sign-in/start {:user/uid %})}))
            who     #(get-in (ask handler %) [:body :user/uid])
            [a b c] (map start! ["ann" "ann" "bob"])]
        (is (= ["ann" "ann" "bob"] (map who [a b c])))
        (jdbc/with-transaction [tx (:datasource store)]
                               (is (nil? (sign-in/end-all! tx "ann"))))
        (is (= [nil nil "bob"] (map who [a b c])))))))
