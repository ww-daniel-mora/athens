(ns athens.features.shortcuts.core
  "The keyboard shortcuts: one list of them, and which one a key press is. It
  runs no command."
  (:require
    [athens.util :as util])
  (:import
    (goog.events
      KeyCodes)))


(defn shortcuts
  "Returns every shortcut, in the order of the help. Each one is a map:

  - `:id`, the keyword that names it
  - `:name`, what it does
  - `:keys`, such as `\"mod+shift+z\"`, where mod is Meta on a Mac and Control elsewhere
  - `:group`, its heading in the help, or nil when the help does not list it

  `pressed` never gives these ids, because Athens does not read them from a key press:

  - `:copy`, `:paste`, `:paste-plain` and the three `:text-` ids, which the browser handles
  - `:slash-menu`, which opens by the text that is typed
  - `:open-in-sidebar`, `:move-node` and `:zoom-graph`, which take a pointer
  - `:zoom-in`, which has the keys of `:open-link`

  The keys of `:back` and `:forward` are those of this computer.

  Keys that write in a text or move in it, such as Enter, Escape and an arrow
  alone, are not shortcuts here."
  []
  (let [navigate (if (util/is-mac?) "mod" "alt")]
    [{:id :search, :name "Toggle Search", :keys "mod+k", :group "App"}
     {:id :ask, :name "Toggle Ask", :keys "mod+shift+k", :group "App"}
     {:id :left-sidebar, :name "Toggle Left Sidebar", :keys "mod+\\", :group "App"}
     {:id :right-sidebar, :name "Toggle Right Sidebar", :keys "mod+shift+\\", :group "App"}
     {:id :text-bigger, :name "Increase Text Size", :keys "mod+plus", :group "App"}
     {:id :text-smaller, :name "Decrease Text Size", :keys "mod+minus", :group "App"}
     {:id :text-reset, :name "Reset Text Size", :keys "mod+0", :group "App"}
     {:id :settings, :name "Open Settings", :keys "mod+comma", :group "App"}
     {:id :theme, :name "Toggle Theme", :keys "alt+t", :group "App"}
     {:id :slash-menu, :name "Autocomplete Menu", :keys "/", :group "Input"}
     {:id :indent, :name "Indent selected block", :keys "tab", :group "Input"}
     {:id :unindent, :name "Unindent selected block", :keys "shift+tab", :group "Input"}
     {:id :undo, :name "Undo", :keys "mod+z", :group "Input"}
     {:id :redo, :name "Redo", :keys "mod+shift+z", :group "Input"}
     {:id :copy, :name "Copy", :keys "mod+c", :group "Input"}
     {:id :paste, :name "Paste", :keys "mod+v", :group "Input"}
     {:id :paste-plain, :name "Paste without formatting", :keys "mod+shift+v", :group "Input"}
     {:id :checkbox, :name "Convert to checkbox", :keys "mod+enter", :group "Input"}
     ;; mod+m alone minimizes the window on a Mac.
     {:id :dictate, :name "Dictate", :keys "alt+m", :group "Input"}
     {:id :comment, :name "Comment on block", :keys "mod+alt+m", :group "Input"}
     {:id :zoom-in, :name "Zoom into current block", :keys "mod+o", :group "Navigation"}
     {:id :zoom-out, :name "Zoom out of current block", :keys "mod+alt+o", :group "Navigation"}
     {:id :open-link, :name "Open page or block link", :keys "mod+o", :group "Navigation"}
     {:id :fold, :name "Fold block", :keys "mod+up", :group "Navigation"}
     {:id :unfold, :name "Unfold block", :keys "mod+down", :group "Navigation"}
     {:id :daily-notes, :name "Open Daily Notes", :keys "alt+d", :group "Navigation"}
     {:id :graph, :name "Open Map", :keys "alt+g", :group "Navigation"}
     {:id :all-pages, :name "Open All Pages", :keys "alt+a", :group "Navigation"}
     {:id :select-previous, :name "Select previous block", :keys "shift+up", :group "Selection"}
     {:id :select-next, :name "Select next block", :keys "shift+down", :group "Selection"}
     {:id :select-all, :name "Select all blocks", :keys "mod+a", :group "Selection"}
     {:id :bold, :name "Bold", :keys "mod+b", :group "Formatting"}
     {:id :italic, :name "Italics", :keys "mod+i", :group "Formatting"}
     {:id :strikethrough, :name "Strikethrough", :keys "mod+y", :group "Formatting"}
     {:id :highlight, :name "Highlight", :keys "mod+h", :group "Formatting"}
     {:id :open-in-sidebar, :name "Open Node in Sidebar", :keys "shift+click", :group "Map"}
     {:id :move-node, :name "Move Node", :keys "click+drag", :group "Map"}
     {:id :zoom-graph, :name "Zoom in/out", :keys "scroll up/down", :group "Map"}
     {:id :underline, :name "Underline", :keys "mod+u"}
     {:id :back, :name "Back", :keys (str navigate "+left")}
     {:id :forward, :name "Forward", :keys (str navigate "+right")}
     {:id :developer-tools, :name "Toggle developer tools", :keys "mod+t"}]))


(defn pressed
  "Returns the `:id` of the shortcut that a key press is, or nil when it is none.

  `press` is a map with the `:key-code` of the key, and with `:shift`, `:alt`,
  `:ctrl` and `:meta`, each true while that key is held. The key code alone says
  which key it is, not the letter that it writes.

  A shortcut also counts with more modifiers held than its keys name, except:

  - Another shortcut on the same key that names one of them wins. Up and Down
    with Shift select blocks, also with mod.
  - `:checkbox` is nil with Shift.
  - `:theme`, `:dictate`, `:daily-notes`, `:graph` and `:all-pages` do not count
    with mod. The same key can then be another shortcut."
  [{:keys [key-code shift alt meta ctrl]}]
  (let [mod?      (util/shortcut-key? meta ctrl)
        navigate? (if (util/is-mac?) meta alt)]
    (condp = key-code
      KeyCodes.LEFT  (when navigate? :back)
      KeyCodes.RIGHT (when navigate? :forward)
      KeyCodes.UP    (cond shift :select-previous mod? :fold)
      KeyCodes.DOWN  (cond shift :select-next mod? :unfold)
      KeyCodes.ENTER (when (and mod? (not shift)) :checkbox)
      KeyCodes.TAB   (if shift :unindent :indent)
      (cond
        mod? (condp = key-code
               KeyCodes.A         :select-all
               KeyCodes.B         :bold
               KeyCodes.H         :highlight
               KeyCodes.I         :italic
               KeyCodes.K         (if shift :ask :search)
               KeyCodes.M         (when alt :comment)
               KeyCodes.O         (if alt :zoom-out :open-link)
               KeyCodes.T         :developer-tools
               KeyCodes.U         :underline
               KeyCodes.Y         :strikethrough
               KeyCodes.Z         (if shift :redo :undo)
               KeyCodes.BACKSLASH (if shift :right-sidebar :left-sidebar)
               KeyCodes.COMMA     :settings
               nil)
        alt  (condp = key-code
               KeyCodes.A :all-pages
               KeyCodes.D :daily-notes
               KeyCodes.G :graph
               KeyCodes.M :dictate
               KeyCodes.T :theme
               nil)))))
