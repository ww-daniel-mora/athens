(ns athens.features.my-tokens.core
  "Your API tokens, with which a program acts for you.

  `athens.features.my-tokens.view` draws them in Settings.")


(def access-names
  "What a token may do, in words, by `:read` and `:write`."
  {:read "read" :write "read and write"})
