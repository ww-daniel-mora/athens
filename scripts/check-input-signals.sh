#!/usr/bin/env bash
# Keeps the two signals of doc/adr/0028-mobile-responsive-web.md (rule 1)
# apart, and keeps hover-only UI visible.
#
# Every file + signal pair found in src/js and src/cljs must be listed:
#   viewport and pointer signals -> test/mobile/signal-inventory.txt
#   hover sites                  -> test/mobile/hover-inventory.md
# An entry that no longer matches anything in source also fails, so both lists
# stay accurate and can shrink.
#
# Keys are file + signal, not line numbers, so a second use of an already
# listed signal in the same file is not reported.
#
# Comments, and ClojureScript strings that span lines (docstrings), are not
# scanned. Style props that depend on the width (`mdDown`, `{base, md}`) are
# not signals here. `pointer: coarse` is one, also in a CSS rule.
#
# Usage: scripts/check-input-signals.sh [--list]
#   --list prints "group<TAB>file<TAB>signal" for every pair found.
# Exit 0 if source and lists agree, 1 otherwise.

set -uo pipefail
export LC_ALL=C

cd "$(dirname "${BASH_SOURCE[0]}")/.." || exit 1

SIGNAL_INVENTORY=test/mobile/signal-inventory.txt
HOVER_INVENTORY=test/mobile/hover-inventory.md

# Prints "group<TAB>file<TAB>signal", one line per unique pair.
scan() {
  find src/js src/cljs -type f \
       \( -name '*.ts' -o -name '*.tsx' -o -name '*.js' -o -name '*.jsx' \
          -o -name '*.cljs' -o -name '*.cljc' \) -print0 |
    xargs -0 awk -v q="'" '
      function sig(group, name, re) { n++; G[n] = group; S[n] = name; R[n] = re }

      BEGIN {
        sig("viewport", "useBreakpointValue", "useBreakpointValue")
        sig("viewport", "useMediaQuery",      "useMediaQuery")
        sig("viewport", "screen/narrow?",     "screen/narrow\\?")
        sig("viewport", "matchMedia-width",   "(matchMedia|matches\\?).*\\((min|max)-width")

        sig("pointer", "usePointerCoarse", "usePointerCoarse")
        sig("pointer", "pointer:coarse",   "pointer: *(coarse|fine)")
        sig("pointer", "screen/coarse-pointer?", "screen/coarse-pointer\\?")
        sig("pointer", "hover:none",       "hover: *none")

        sig("hover", "_hover",         "_hover")
        sig("hover", "_groupHover",    "_groupHover")
        sig("hover", "_peerHover",     "_peerHover")
        sig("hover", ":hover",         ":hover")
        sig("hover", "onMouseEnter",   "onMouseEnter")
        sig("hover", "onMouseOver",    "onMouseOver")
        sig("hover", "onMouseLeave",   "onMouseLeave")
        sig("hover", "onMouseMove",    "onMouseMove")
        sig("hover", "on-mouse-enter", "on-mouse-enter")
        sig("hover", "on-mouse-over",  "on-mouse-over")
        sig("hover", "on-mouse-leave", "on-mouse-leave")
        sig("hover", "on-mouse-move",  "on-mouse-move")
        sig("hover", "onPointerEnter", "onPointerEnter")
        sig("hover", "onPointerOver",  "onPointerOver")
        sig("hover", "onNodeHover",    "onNodeHover")
        sig("hover", "onLinkHover",    "onLinkHover")
        # The layer style that shows a control on hover.
        sig("hover", "revealOnHover", "layerStyle(=| +).revealOnHover")
        # Tooltips open on hover without any of the spellings above.
        sig("hover", "tooltip",
            "(<|:> )SimpleTooltip([^A-Za-z]|$)|<Tooltip\\.Root")
      }

      # Returns the line without comments. state carries over between lines:
      # "" code, "/*" block comment, or the quote character of an open string.
      function strip(line,    i, c, two, out, buf, len, prev) {
        out = ""; buf = ""; len = length(line)
        for (i = 1; i <= len; i++) {
          c = substr(line, i, 1); two = substr(line, i, 2)
          if (state == "/*") {
            if (two == "*/") { state = ""; i++ }
          } else if (state != "") {
            buf = buf c
            if (c == "\\") { buf = buf substr(line, ++i, 1) }
            else if (c == state) {
              if (!(clj && multi)) out = out buf
              buf = ""; state = ""; multi = 0
            }
          } else if (clj) {
            if (c == ";") break
            if (c == "\\") { out = out two; i++ }
            else if (c == "\"") { state = c; buf = c }
            else out = out c
          } else {
            prev = i > 1 ? substr(line, i - 1, 1) : ""
            if (two == "//" && prev != ":") break
            if (two == "/*") { state = "/*"; i++ }
            else if (c == "\"" || c == q || c == "`") { state = c; buf = c }
            else out = out c
          }
        }
        # Still inside a string at end of line. CLJS: a docstring, dropped.
        # JS: keep the text; a quote other than a backtick cannot span lines
        # (it is usually an apostrophe in JSX text).
        if (state != "" && state != "/*") {
          if (clj) multi = 1
          else {
            out = out buf
            if (state != "`") state = ""
          }
        }
        return out
      }

      FNR == 1 { state = ""; multi = 0; clj = (FILENAME ~ /\.clj[sc]$/) }

      {
        code = strip($0)
        for (i = 1; i <= n; i++)
          if (code ~ R[i]) print G[i] "\t" FILENAME "\t" S[i]
      }
    ' | sort -u
}

if [ "${1:-}" = "--list" ]; then
  scan
  exit 0
fi

for f in "$SIGNAL_INVENTORY" "$HOVER_INVENTORY"; do
  [ -f "$f" ] || { echo "FAIL: $f is missing" >&2; exit 1; }
done

FAILED=0
fail() {
  echo "FAIL: $1" >&2
  FAILED=1
}

FOUND=$(scan)
[ -n "$FOUND" ] || { echo "FAIL: no signals found at all - the scan is broken" >&2; exit 1; }

FOUND_SIGNALS=$(echo "$FOUND" | awk -F'\t' '$1 != "hover" { print $2 "\t" $3 }' | sort -u)
FOUND_HOVER=$(echo "$FOUND" | awk -F'\t' '$1 == "hover" { print $2 "\t" $3 }' | sort -u)

# Lines: file | signal | layout or input-mode | reason
LISTED_SIGNALS=$(awk -F' *[|] *' '
  /^[[:space:]]*(#|$)/ { next }
  { print $1 "\t" $2 }' "$SIGNAL_INVENTORY" | sort -u)

BAD=$(awk -F' *[|] *' '
  /^[[:space:]]*(#|$)/ { next }
  NF < 4 || $3 !~ /^(layout|input-mode)$/ || $4 == "" { print FNR ": " $0 }' "$SIGNAL_INVENTORY")
[ -z "$BAD" ] || fail "malformed line(s) in $SIGNAL_INVENTORY:"$'\n'"$BAD"

# Inventory rows: | file | signal | what it does | classification | tap equivalent |
# File and signal may be wrapped in backticks.
LISTED_HOVER=$(awk -F' *[|] *' '
  /^[|] *`?src\// { gsub(/`/, ""); print $2 "\t" $3 }' "$HOVER_INVENTORY" | sort -u)

BAD=$(awk -F' *[|] *' '
  /^[|] *`?src\// {
    reveals = ($5 == "reveals action" || $5 == "reveals information")
    if (NF != 7 || $4 == "" || !(reveals || $5 == "styling only") || (reveals && $6 == ""))
      print FNR ": " $0
  }' "$HOVER_INVENTORY")
[ -z "$BAD" ] || fail "malformed row(s) in $HOVER_INVENTORY:"$'\n'"$BAD"

# compare <found> <listed> <list file> <what>
compare() {
  local file signal
  while IFS=$'\t' read -r file signal; do
    [ -n "$file" ] || continue
    fail "unlisted $4: $file uses $signal - add it to $3"
  done < <(comm -23 <(echo "$1") <(echo "$2"))
  while IFS=$'\t' read -r file signal; do
    [ -n "$file" ] || continue
    fail "stale entry in $3: $file no longer uses $signal - remove it"
  done < <(comm -13 <(echo "$1") <(echo "$2"))
}

compare "$FOUND_SIGNALS" "$LISTED_SIGNALS" "$SIGNAL_INVENTORY" "signal"
compare "$FOUND_HOVER" "$LISTED_HOVER" "$HOVER_INVENTORY" "hover site"

[ "$FAILED" -eq 0 ] || exit 1

echo "PASS: $(echo "$FOUND_SIGNALS" | wc -l) viewport/pointer and $(echo "$FOUND_HOVER" | wc -l) hover file+signal pairs are all listed."
