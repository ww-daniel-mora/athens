(ns athens.views.blocks.slash-commands
  "The commands that a feature adds to the \"/\" menu of the editor. A feature adds
  them when it loads, so something in the app has to require it.

  A command is a map:

  - `:id`: its name. A command with the same id replaces it.
  - `:entries`: a function of the state of the app that returns the entries to show
    now, none when the command does not apply. An entry is a map with `:caption`,
    `:icon` and optionally `:section`, the label above it.
  - `:run!`: what a picked entry does. It gets a map and the caption. The map has the
    `:uid` of the block, the `:text` of the block without what was typed for the
    menu, and `:before`, the text before that.
  - `:after`: the caption of a built-in entry that the entries follow. Optional.
  - `:rank`: the order among commands in one place, lowest first. Optional, default 0.
  - `:waiting?` and `:when-here!`: for entries that can be on their way. The first
    checks whether some are. The second calls the function that it gets when all are
    here. Optional.

  The built-in entries keep their order. The entries of a command with `:after`
  come right after that entry. All others come at the end, as do those whose
  `:after` entry is not in the menu now. In one place, commands go by `:rank` and
  then by `:id`, and each keeps the order of its own entries.")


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
  (let [in-order  (sort-by (juxt #(:rank % 0) (comp str :id)) (vals @commands))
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
