module.exports = function cldrDataUnavailable() {
  throw new Error("Full CLDR data is not bundled in the Athens browser client");
};
