(ns athens.lib.sqlite.core-test
  (:require
    [athens.lib.sqlite.core :as sqlite]
    [clojure.test           :refer [deftest is testing]]
    [next.jdbc              :as jdbc])
  (:import
    (clojure.lang
      ExceptionInfo)
    (java.io
      File)
    (org.sqlite
      SQLiteException)))


(defn- with-file
  "Calls `f` with a store of a new SQLite file that has one table."
  [f]
  (let [file  (File/createTempFile "athens-sqlite-test" ".sqlite")
        store {:datasource (jdbc/get-datasource (str "jdbc:sqlite:" (.getPath file)))
               :path       (.getPath file)}]
    (try
      (jdbc/execute! (:datasource store) ["CREATE TABLE t (id TEXT PRIMARY KEY, name TEXT NOT NULL CHECK (name <> ''))"])
      (f store)
      (finally (.delete file)))))


(defn- names
  [store]
  (mapv :t/name (jdbc/execute! (:datasource store) ["SELECT name FROM t ORDER BY id"])))


(defn- insert!
  [source id value]
  (jdbc/execute-one! (sqlite/connectable source) ["INSERT INTO t VALUES (?, ?)" id value]))


(defn- thrown-by
  [f]
  (try (f) nil (catch Throwable ex ex)))


(deftest running-a-statement
  (with-file
    (fn [store]
      (testing "on the data source of a store"
        (is (identical? (:datasource store) (sqlite/connectable store)))
        (insert! store "a" "Ann")
        (is (= ["Ann"] (names store))))
      (testing "on an open transaction, which it then belongs to"
        (is (thrown? ExceptionInfo
              (jdbc/with-transaction [tx (:datasource store)]
                                     (is (identical? tx (sqlite/connectable tx)))
                                     (insert! tx "b" "Bob")
                                     (throw (ex-info "undo" {})))))
        (is (= ["Ann"] (names store)))))))


(deftest whether-a-statement-changed-a-row
  (testing "a number of rows"
    (is (true? (sqlite/changed? 1)))
    (is (true? (sqlite/changed? 3)))
    (is (false? (sqlite/changed? 0))))
  (testing "a map with a count, under either key"
    (is (true? (sqlite/changed? {:next.jdbc/update-count 2})))
    (is (true? (sqlite/changed? {:update-count 2})))
    (is (false? (sqlite/changed? {:next.jdbc/update-count 0})))
    (is (false? (sqlite/changed? {:update-count 0})))
    (is (false? (sqlite/changed? {}))))
  (testing "a sequence of these, when one of them changed a row"
    (is (true? (sqlite/changed? [0 {:update-count 1}])))
    (is (false? (sqlite/changed? [0 {:update-count 0}])))
    (is (false? (sqlite/changed? []))))
  (testing "nothing else"
    (is (false? (sqlite/changed? nil)))
    (is (false? (sqlite/changed? "1"))))
  (testing "what a real statement answers"
    (with-file
      (fn [store]
        (insert! store "a" "Ann")
        (is (true? (sqlite/changed? (jdbc/execute-one! (:datasource store) ["UPDATE t SET name = 'A' WHERE id = 'a'"]))))
        (is (false? (sqlite/changed? (jdbc/execute-one! (:datasource store) ["UPDATE t SET name = 'B' WHERE id = 'x'"]))))))))


(deftest refusing-what-conflicts
  (with-file
    (fn [store]
      (insert! store "a" "Ann")
      (testing "returns the value of the last form of the body"
        (is (= 2 (sqlite/refusing-conflicts (insert! store "b" "Bob") 2))))
      (testing "refuses a unique value that is taken, with the cause"
        (let [ex (thrown-by #(sqlite/refusing-conflicts (insert! store "a" "Again")))]
          (is (= {:refused :conflict} (ex-data ex)))
          (is (= "The requested account, identity, or invitation conflicts with existing state." (ex-message ex)))
          (is (instance? SQLiteException (ex-cause ex)))))
      (testing "and every other constraint"
        (is (= {:refused :conflict} (ex-data (thrown-by #(sqlite/refusing-conflicts (insert! store "c" ""))))))
        (is (= {:refused :conflict} (ex-data (thrown-by #(sqlite/refusing-conflicts (insert! store "c" nil)))))))
      (testing "also one that is the cause of another exception"
        (is (= {:refused :conflict}
               (ex-data (thrown-by #(sqlite/refusing-conflicts
                                      (try (insert! store "a" "Again")
                                           (catch Exception ex (throw (RuntimeException. "wrapped" ex))))))))))
      (testing "throws every other exception as it is"
        (let [mine (IllegalStateException. "mine")]
          (is (identical? mine (thrown-by #(sqlite/refusing-conflicts (throw mine))))))
        (is (instance? SQLiteException
                       (thrown-by #(sqlite/refusing-conflicts
                                     (jdbc/execute! (:datasource store) ["SELECT * FROM nowhere"])))))))))
