(ns athens.lib.scim.core
  "Answers a directory, such as Okta or Microsoft Entra, that keeps the people and groups of
  a program up to date with SCIM 2.0 (RFC 7643 and RFC 7644).

  A person is a map with these keys. A text that is not known is nil.

  - `:id`, the id that this program gave them
  - `:external-id`, the id that the directory has for them
  - `:user-name`, what they sign in with at the directory
  - `:email`, one address
  - `:display-name`, `:formatted-name`, `:given-name` and `:family-name`
  - `:active?`, whether they may use the program
  - `:created-at` and `:updated-at`, instants in UTC as ISO 8601 text

  A group is a map with `:id`, `:external-id`, `:name`, `:member-ids`, `:created-at` and
  `:updated-at`. `:member-ids` are the ids of people, in no order.

  Everything else that a directory says about people, such as a phone number, is not read."
  (:require
    [athens.lib.logging.core :as log]
    [athens.lib.secrets.core :as secrets]
    [clojure.data.json       :as json]
    [clojure.java.io         :as io]
    [clojure.string          :as str])
  (:import
    (clojure.asm
      ClassWriter
      Opcodes
      Type)
    (clojure.lang
      Compiler
      DynamicClassLoader
      ExceptionInfo
      RT)
    (de.captaingoldfish.scim.sdk.common.constants
      ClassPathReferences
      ScimType$RFC7644)
    (de.captaingoldfish.scim.sdk.common.constants.enums
      HttpMethod)
    (de.captaingoldfish.scim.sdk.common.exceptions
      BadRequestException
      ConflictException
      NotImplementedException
      ResourceNotFoundException
      ScimException
      UnauthenticatedException)
    (de.captaingoldfish.scim.sdk.common.resources
      Group
      ResourceNode
      ServiceProvider
      User)
    (de.captaingoldfish.scim.sdk.common.resources.complex
      FilterConfig
      Meta
      Name
      PatchConfig
      SortConfig)
    (de.captaingoldfish.scim.sdk.common.resources.multicomplex
      AuthenticationScheme
      Email
      Member
      MultiComplexNode)
    (de.captaingoldfish.scim.sdk.common.response
      ErrorResponse
      ScimResponse)
    (de.captaingoldfish.scim.sdk.common.utils
      JsonHelper)
    (de.captaingoldfish.scim.sdk.server.endpoints
      Context
      EndpointDefinition
      ResourceEndpoint
      ResourceHandler)
    (de.captaingoldfish.scim.sdk.server.endpoints.authorize
      Authorization)
    (de.captaingoldfish.scim.sdk.server.response
      PartialListResponse)
    (de.captaingoldfish.scim.sdk.server.schemas
      ResourceType)
    (de.captaingoldfish.scim.sdk.server.schemas.custom
      ResourceTypeFeatures)
    (java.time
      Instant)
    (java.util
      List
      Optional)))


(def path
  "Where the addresses of SCIM begin. What a directory is given as the address of the
  program ends in it."
  "/scim/v2")


(def ^:private most-results
  "How many people or groups one answer holds at most."
  200)


;; Between the objects of the library and maps

(defn- value
  [^Optional optional]
  (let [found (.orElse optional nil)]
    (if (string? found)
      (not-empty (str/trim found))
      found)))


(defn- meta-of
  [{:keys [created-at updated-at]} kind]
  (-> (Meta/builder)
      (.resourceType kind)
      (.created (Instant/parse created-at))
      (.lastModified (Instant/parse updated-at))
      .build))


(defn- ->user
  [{:keys [id external-id user-name email display-name formatted-name given-name family-name active?] :as person}]
  (-> (User/builder)
      (.id id)
      (.externalId external-id)
      (.userName user-name)
      (.displayName display-name)
      (.name (when (or formatted-name given-name family-name)
               (-> (Name/builder) (.formatted formatted-name) (.givenName given-name) (.familyName family-name) .build)))
      (.emails (when email
                 [(-> (Email/builder) (.value email) (.type "work") (.primary true) .build)]))
      (.active (boolean active?))
      (.meta (meta-of person "User"))
      .build))


(defn- best-email
  [^User user]
  (let [emails (filter #(value (.getValue ^MultiComplexNode %)) (.getEmails user))
        email  (or (some #(when (.isPrimary ^MultiComplexNode %) %) emails)
                   (some #(when (= "work" (value (.getType ^MultiComplexNode %))) %) emails)
                   (first emails))]
    (some-> ^MultiComplexNode email .getValue value)))


(defn- user->
  [^User user]
  (let [^Name full-name (value (.getName user))]
    {:id             (value (.getId user))
     :external-id    (value (.getExternalId user))
     :user-name      (value (.getUserName user))
     :email          (best-email user)
     :display-name   (value (.getDisplayName user))
     :formatted-name (some-> full-name .getFormatted value)
     :given-name     (some-> full-name .getGivenName value)
     :family-name    (some-> full-name .getFamilyName value)
     :active?        (not (false? (value (.isActive user))))}))


(defn- ->group
  [{:keys [id external-id member-ids] group-name :name :as group}]
  (-> (Group/builder)
      (.id id)
      (.externalId external-id)
      (.displayName group-name)
      (.members (mapv #(-> (Member/builder) (.value %) (.type "User") .build) member-ids))
      (.meta (meta-of group "Group"))
      .build))


(defn- group->
  [^Group group]
  {:id          (value (.getId group))
   :external-id (value (.getExternalId group))
   :name        (value (.getDisplayName group))
   :member-ids  (into [] (comp (keep #(value (.getValue ^MultiComplexNode %))) (distinct)) (.getMembers group))})


;; The two kinds of things that a directory sends

(defn- refusal
  "What the directory is told when a function that the caller gave throws."
  [ex]
  (let [^String message (ex-message ex)]
    (case (:scim/refused (ex-data ex))
      :taken   (ConflictException. message ScimType$RFC7644/UNIQUENESS)
      :invalid (BadRequestException. message ScimType$RFC7644/INVALID_VALUE)
      ex)))


(defmacro ^:private refusing
  [& body]
  `(try ~@body
        (catch ExceptionInfo ex#
          (throw (refusal ex#)))))


(defn- found
  [id thing]
  (or thing (throw (ResourceNotFoundException. (str "There is nothing here with the id " id)))))


(defn- handler-class
  "A class that extends the handler of the library for things of `type`. The library finds
  out the type from the generic superclass, which no class has that Clojure makes. So this
  writes an abstract class that says nothing but that."
  [^DynamicClassLoader loader ^Class type]
  (let [super     (Type/getInternalName ResourceHandler)
        class-name (str "athens.lib.scim." (.getSimpleName type) "Handler")
        writer    (doto (ClassWriter. ClassWriter/COMPUTE_MAXS)
                    (.visit Opcodes/V1_8
                            (+ Opcodes/ACC_PUBLIC Opcodes/ACC_ABSTRACT Opcodes/ACC_SUPER)
                            (str/replace class-name "." "/")
                            (str "L" super "<" (Type/getDescriptor type) ">;")
                            super
                            nil))]
    (doto (.visitMethod writer Opcodes/ACC_PUBLIC "<init>" "()V" nil nil)
      .visitCode
      (.visitVarInsn Opcodes/ALOAD 0)
      (.visitMethodInsn Opcodes/INVOKESPECIAL super "<init>" "()V" false)
      (.visitInsn Opcodes/RETURN)
      (.visitMaxs 0 0)
      .visitEnd)
    (.visitEnd writer)
    (.defineClass loader class-name (.toByteArray writer) nil)))


(defn- proxy-class
  "`get-proxy-class` puts its class in the loader of the compiler, which there is only while
  something is compiled."
  [type]
  (let [loader (RT/makeClassLoader)]
    (with-bindings {Compiler/LOADER loader}
      (get-proxy-class (handler-class loader type)))))


(defn- resource-handler
  [type ->resource resource-> {:keys [all one add! replace! remove!]}]
  (-> (construct-proxy (proxy-class type))
      (init-proxy
        {"createResource"
         (fn [_ resource _context]
           (refusing (->resource (add! (resource-> resource)))))

         "getResource"
         (fn [_ id _attributes _excluded _context]
           (some-> (one id) ->resource))

         "listResources"
         (fn [_ _start _count _filter _sort-by _order _attributes _excluded _context]
           (let [resources (mapv ->resource (all))]
             (-> (PartialListResponse/builder)
                 (.resources resources)
                 (.totalResults (count resources))
                 .build)))

         "updateResource"
         (fn [_ ^ResourceNode resource _context]
           (let [id (value (.getId resource))]
             (refusing (->resource (found id (replace! (resource-> resource)))))))

         "deleteResource"
         (fn [_ id _context]
           (refusing (found id (remove! id)))
           nil)})))


(def ^:private read-attributes
  "The attributes that the schemas keep. A person's phone number has no use here."
  #{"id" "externalId" "userName" "name" "displayName" "active" "emails" "members"})


(defn- json-resource
  [path]
  (json/read-str (slurp (io/resource (str/replace path #"^/" "")))))


(defn- definition
  [resource-type schema handler]
  (let [node #(JsonHelper/readJsonDocument (json/write-str %))]
    (EndpointDefinition. (node (dissoc (json-resource resource-type) "schemaExtensions"))
                         (node (update (json-resource schema) "attributes"
                                       (partial filterv #(read-attributes (get % "name")))))
                         []
                         handler)))


(defn- authentication
  []
  [(-> (AuthenticationScheme/builder)
       (.name "OAuth Bearer Token")
       (.description "A token in the header Authorization")
       (.type "oauthbearertoken")
       .build)])


(defn- service-provider
  []
  (-> (ServiceProvider/builder)
      (.filterConfig (-> (FilterConfig/builder) (.supported true) (.maxResults (int most-results)) .build))
      (.sortConfig (-> (SortConfig/builder) (.supported true) .build))
      (.patchConfig (-> (PatchConfig/builder)
                        (.supported true)
                        ;; A directory sends what it has, also what is not read here.
                        (.ignoreUnknownAttributes true)
                        ;; Nor is it wrong to take away what is not there.
                        (.doNotFailOnNoTarget true)
                        ;; Entra changes an address with a filter, also when there is none yet.
                        (.activateMsAzureFilterWorkaround true)
                        .build))
      (.authenticationSchemes (authentication))
      (.lenientContentTypeChecking true)
      .build))


(defn- endpoint
  [people groups]
  (let [endpoint (ResourceEndpoint. (service-provider) (make-array EndpointDefinition 0))]
    (doseq [definition [(definition ClassPathReferences/USER_RESOURCE_TYPE_JSON ClassPathReferences/USER_SCHEMA_JSON
                          (resource-handler User ->user user-> people))
                        (definition ClassPathReferences/GROUP_RESOURCE_TYPE_JSON ClassPathReferences/GROUP_SCHEMA_JSON
                          (resource-handler Group ->group group-> groups))]]
      (.setFeatures ^ResourceType (.registerEndpoint endpoint definition)
                    (-> (ResourceTypeFeatures/builder) (.autoFiltering true) (.autoSorting true) .build)))
    endpoint))


;; HTTP

(defn- answer
  [^ScimResponse response]
  (let [status (.getHttpStatus response)
        body   (when-not (= 204 status) (str response))]
    {:status  status
     :headers (assoc (into {} (.getHttpHeaders response)) "Content-Type" "application/scim+json; charset=utf-8")
     :body    body}))


(defn- address
  [{:keys [scheme uri query-string headers]}]
  (str (name scheme) "://" (get headers "host") uri (when query-string (str "?" query-string))))


(defn- ours?
  [uri]
  (or (= path uri) (str/starts-with? uri (str path "/"))))


(def ^:private everything-allowed
  "`handler` looks at the token before the library sees a request."
  (reify Authorization
    (getClientRoles [_] #{})

    (authenticate [_ _headers _parameters] true)))


(defn- token-of
  [{:keys [headers]}]
  (second (re-matches #"(?i)bearer +(\S+) *" (get headers "authorization" ""))))


(defn- refused
  "Something that is no refusal is for whoever answers a request that failed. The library
  would tell the directory its message."
  [^ErrorResponse response]
  (let [ex    (.getScimException response)
        cause (some-> ex ex-cause)]
    (when (and (<= 500 (.getHttpStatus response)) cause (not (instance? ScimException cause)))
      (throw cause))
    (log/info "A request of the directory was refused." {:status (.getHttpStatus response)})
    (answer response)))


(defn handler
  "Returns the Ring handler of everything below `path`. It returns nil for any other address.
  A request needs the header `Authorization: Bearer` with `token`, and gets 401 without it.
  `:scheme` of a request has to be the one that the directory used.

  `people` and `groups` are maps of functions:

  - `:all`, without arguments, returns all of them.
  - `:one` returns the one with an id, or nil.
  - `:add!` is given a new one, without `:id`, `:created-at` and `:updated-at`, and returns it
    as it was saved.
  - `:replace!` is given one as it has to be from now on, with its `:id`, and returns it as it
    was saved. It returns nil when there is none. A person may lose a text that they had.
  - `:remove!` is given an id, and returns nil when there is none.

  They refuse with an ex-info whose message is for the directory. Its data has
  `:scim/refused`, `:taken` when another one has what must be unique, or `:invalid`. Every
  other exception is thrown by the handler, and the directory is not told.

  One change is made at a time, as a directory can send two for the same group at once."
  [token people groups]
  (let [^ResourceEndpoint endpoint (endpoint people groups)
        changing (Object.)
        ask      (fn [{:keys [request-method body headers] :as request}]
                   (.handleRequest endpoint
                                   (address request)
                                   (HttpMethod/valueOf (str/upper-case (name request-method)))
                                   (some-> body slurp)
                                   (select-keys headers ["content-type"])
                                   (Context. everything-allowed)))]
    (fn [{:keys [uri request-method] :as request}]
      (when (ours? uri)
        (cond
          (not (secrets/same? (token-of request) token))
          (answer (ErrorResponse. (UnauthenticatedException. "The token is missing or wrong." ^List (authentication) "SCIM")))

          (not (#{:get :post :put :patch :delete} request-method))
          (assoc (answer (ErrorResponse. (NotImplementedException. "There is no such request."))) :status 405)

          :else
          (let [response (if (= :get request-method)
                           (ask request)
                           (locking changing (ask request)))]
            (if (instance? ErrorResponse response)
              (refused response)
              (answer response))))))))
