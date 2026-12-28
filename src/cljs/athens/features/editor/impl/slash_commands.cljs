(ns ^:no-doc athens.features.editor.impl.slash-commands
  "The commands that features add to the \"/\" menu. For what a command is, see
  `athens.features.editor.core/add-command!`.")


(defonce ^:private commands (atom {}))


(defn add-command!
  "Adds the command to the menu."
  [{:keys [id] :as command}]
  (swap! commands assoc id command)
  nil)


(defn- entry
  [id {:keys [caption icon section]}]
  [caption icon [::command id] nil nil section])


(defn with-added
  "The entries of the menu: `built-in` with the entries of the commands. Each entry is
  a vector of the caption, the icon, what it writes or does, its keys, how far back
  the cursor goes and the label above it."
  [built-in db]
  (let [in-order  (sort-by (comp str :id) (vals @commands))
        captions  (set (map first built-in))
        entries   (fn [commands]
                    (for [{:keys [id] :as command} commands
                          e ((:entries command) db)]
                      (entry id e)))
        ;; A command whose place is not in the menu now goes to the end.
        after     (group-by (comp captions :after) in-order)]
    (-> []
        (into (mapcat (fn [[caption :as built]]
                        (cons built (entries (get after caption)))))
              built-in)
        (into (entries (get after nil))))))


(defn added?
  "Checks whether what an entry does is to run a command that was added."
  [expansion]
  (and (vector? expansion) (= ::command (first expansion))))


(defn run-command!
  "Runs the command of an entry, see `:run!`."
  [[_ id] context caption]
  ((:run! (get @commands id)) context caption))


(defn waiting?
  "Checks whether some entries are on their way."
  []
  (boolean (some (fn [{:keys [waiting?]}] (and waiting? (waiting?)))
                 (vals @commands))))


(defn when-here!
  "Calls `f` when the entries that are on their way are here, once for each command that
  waits."
  [f]
  (doseq [{:keys [waiting? when-here!]} (vals @commands)
          :when (and waiting? (waiting?))]
    (when-here! f)))
