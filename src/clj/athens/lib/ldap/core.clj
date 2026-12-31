(ns athens.lib.ldap.core
  "Reads the people and groups of an LDAP directory (RFC 4511), such as LLDAP or OpenLDAP.
  Nothing is ever written to it.

  What was read is a map with `:people` and `:groups`, in no order.

  A person is a map with these keys. A text that is not known is nil.

  - `:id`, the id that the directory gave them, which stays the same when they get another name
  - `:user-name`, the `uid`, or the id when there is none
  - `:email`, the first `mail`
  - `:display-name`, the `displayName`, or else the `cn`
  - `:photo`, their picture as the directory keeps it, a byte array, or nil

  A group is a map with `:id`, `:name`, the `cn`, and `:member-ids`, the ids of the people
  in it, each once. A member who is not among the people is left out. So is a group in a group:
  its people are not in the outer one."
  (:require
    [clojure.string :as str])
  (:import
    (com.unboundid.asn1
      ASN1OctetString)
    (com.unboundid.ldap.sdk
      DN
      Entry
      Filter
      LDAPConnection
      LDAPConnectionOptions
      LDAPException
      LDAPURL
      SearchRequest
      SearchScope)
    (com.unboundid.ldap.sdk.controls
      SimplePagedResultsControl)
    (com.unboundid.util.ssl
      HostNameSSLSocketVerifier
      SSLUtil)
    (javax.net
      SocketFactory)))


(def ^:private page-size
  "How many entries one answer holds. Directories refuse to give too many at once."
  500)


(def ^:private connect-timeout-ms 10000)
(def ^:private answer-timeout-ms 60000)


(def ^:private member-attributes
  "The first two hold the names (DN) of entries, the last holds a `uid`."
  ["member" "uniqueMember" "memberUid"])


(defn- text
  [^Entry entry ^String attribute]
  (some-> (.getAttributeValue entry attribute) str/trim not-empty))


(defn- needed
  "Whoever has no id would look like someone who left, so nothing of such a directory counts."
  [entry attribute]
  (or (text entry attribute)
      (throw (ex-info (str "Something in the LDAP directory has no " attribute ", or this account may not read it.") {}))))


(defn- same-dn
  "One text for each way to write a name. Returns nil when it is no name."
  [value]
  (when (DN/isValidDN value)
    (DN/normalize value)))


(defn- not-empty-bytes
  [^bytes value]
  (when (and value (pos? (alength value)))
    value))


(defn- ->person
  [{:keys [id-attribute photo-attribute]} ^Entry entry]
  (let [id (needed entry id-attribute)]
    {:id           id
     :user-name    (or (text entry "uid") id)
     :email        (text entry "mail")
     :display-name (or (text entry "displayName") (text entry "cn"))
     :photo        (when photo-attribute
                     (not-empty-bytes (.getAttributeValueBytes entry photo-attribute)))}))


(defn- ->group
  [id-attribute id-of ^Entry entry]
  {:id         (needed entry id-attribute)
   :name       (needed entry "cn")
   :member-ids (into []
                     (comp (mapcat #(.getAttributeValues entry ^String %))
                           (remove str/blank?)
                           (keep id-of)
                           (distinct))
                     member-attributes)})


(defn- ids-by-name
  "A function from what a group says of a member to the id of that person."
  [entries people]
  (let [by-dn  (into {} (map (fn [^Entry entry {:keys [id]}] [(same-dn (.getDN entry)) id]) entries people))
        by-uid (into {} (map (juxt (comp str/lower-case :user-name) :id)) people)]
    (fn [value]
      (or (get by-dn (same-dn value))
          (get by-uid (str/lower-case value))))))


(defn- search
  "Every entry below `base-dn` that fits, or an exception: never a part of them."
  [^LDAPConnection connection base-dn ^Filter wanted attributes]
  (loop [^ASN1OctetString cookie nil
         found                   []]
    (let [request (doto (SearchRequest. ^String base-dn SearchScope/SUB wanted ^"[Ljava.lang.String;" (into-array String attributes))
                    ;; Not critical: one that does not know pages gives everything at once.
                    (.addControl (SimplePagedResultsControl. (int page-size) cookie false)))
          result  (.search connection request)
          found   (into found (.getSearchEntries result))
          page    (SimplePagedResultsControl/get result)]
      (if (and page (.moreResultsToReturn page))
        (recur (.getCookie page) found)
        found))))


(defn- connect
  ^LDAPConnection [^LDAPURL url {:keys [bind-dn password]}]
  (let [encrypted? (= "ldaps" (.getScheme url))
        options    (doto (LDAPConnectionOptions.)
                     (.setConnectTimeoutMillis connect-timeout-ms)
                     (.setResponseTimeoutMillis answer-timeout-ms)
                     (.setSSLSocketVerifier (HostNameSSLSocketVerifier. true)))
        sockets    (if encrypted?
                     (.createSSLSocketFactory (SSLUtil.))
                     (SocketFactory/getDefault))
        connection (LDAPConnection. ^SocketFactory sockets options (.getHost url) (.getPort url))]
    (try
      (when bind-dn
        (.bind connection ^String bind-dn ^String password))
      connection
      (catch Throwable ex
        (.close connection)
        (throw ex)))))


(defn- read-all
  [url {:keys [base-dn id-attribute photo-attribute] :as settings} people-filter group-filter]
  (try
    (with-open [connection (connect url settings)]
      (let [entries (search connection base-dn people-filter
                            (cond-> [id-attribute "uid" "mail" "displayName" "cn"] photo-attribute (conj photo-attribute)))
            people  (mapv #(->person settings %) entries)
            id-of   (ids-by-name entries people)]
        {:people people
         :groups (mapv #(->group id-attribute id-of %)
                       (search connection base-dn group-filter (into [id-attribute "cn"] member-attributes)))}))
    (catch LDAPException ex
      ;; Not its message, which can hold what is in the directory.
      (throw (ex-info (str "The LDAP directory could not be read: " (.getName (.getResultCode ex)) ".") {})))))


(defn- address?
  [value]
  (let [url (LDAPURL. ^String value)]
    (and (contains? #{"ldap" "ldaps"} (.getScheme url))
         (not (str/blank? (.getHost url))))))


(defn- given?
  [value]
  (and (string? value) (not (str/blank? value))))


(defn- require-setting!
  "What the library throws says nothing of which setting it is about."
  [settings k right? what]
  (let [value (get settings k)]
    (when-not (and (given? value)
                   (try (right? value) (catch LDAPException _ false)))
      (throw (ex-info (str "The setting " k " of :ldap has to be " what ".") {})))))


(defn reader
  "Returns a function without arguments that reads everything in the directory. It throws when
  that did not work completely, with a message that has no secret and nobody's name in it.

  `settings` has these keys:

  - `:url`, such as `ldap://localhost:389`, or `ldaps://` for an encrypted connection. The
    certificate has to be one that Java trusts, for that host.
  - `:bind-dn` and `:password`, the account that reads. Without `:bind-dn` nobody signs in.
  - `:base-dn`, the entry below which people and groups are
  - `:people-filter` and `:group-filter`, LDAP filters (RFC 4515) that say which they are
  - `:id-attribute`, the attribute with the id of a person or group
  - `:photo-attribute`, the one with the picture of a person. Without it nobody has one.

  Throws when one of these is not what it has to be. It does not connect yet."
  [{:keys [url bind-dn photo-attribute people-filter group-filter] :as settings}]
  (require-setting! settings :url address? "an address that begins with ldap:// or ldaps://")
  (require-setting! settings :base-dn same-dn "the name of an entry, such as dc=example,dc=com")
  (doseq [k [:people-filter :group-filter]]
    (require-setting! settings k #(Filter/create %) "an LDAP filter"))
  (require-setting! settings :id-attribute given? "the name of an attribute")
  (when photo-attribute
    (require-setting! settings :photo-attribute given? "the name of an attribute"))
  (when bind-dn
    (require-setting! settings :bind-dn same-dn "the name of an entry")
    (require-setting! settings :password given? "there when :bind-dn is"))
  (let [url           (LDAPURL. ^String url)
        people-filter (Filter/create people-filter)
        group-filter  (Filter/create group-filter)]
    #(read-all url settings people-filter group-filter)))
