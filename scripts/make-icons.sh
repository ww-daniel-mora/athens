#!/usr/bin/env bash
# Draws the home-screen icons from the logo, resources/public/favicon.svg.
# Needs ImageMagick. Run it again after the logo changes and commit the result.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../resources/public"

# The logo without its rounded white tile, on a full white square of $1 units.
# Android crops a maskable icon to a circle of 80% of its width, so the square
# must be large enough for that circle to hold the whole logo.
on_square() {
  local side=$1
  local x y
  x=$(awk "BEGIN { print 62 - $side / 2 }")
  y=$x
  sed -e "s|width=\"124\" height=\"124\" viewBox=\"0 0 124 124\"|width=\"$side\" height=\"$side\" viewBox=\"$x $y $side $side\"|" \
      -e "s|<rect width=\"124\" height=\"124\" rx=\"32\" fill=\"white\"/>|<rect x=\"$x\" y=\"$y\" width=\"$side\" height=\"$side\" fill=\"white\"/>|" \
      favicon.svg
}

# png SIZE FILE, reading SVG from standard input.
png() {
  convert -background none -density 600 svg:- -resize "$1x$1" -depth 8 -strip "PNG32:icons/$2"
}

mkdir -p icons
png 192 icon-192.png < favicon.svg
png 512 icon-512.png < favicon.svg
on_square 160 | png 512 icon-maskable-512.png
# iOS rounds the corners itself and paints transparency black.
on_square 140 | png 180 apple-touch-icon.png
