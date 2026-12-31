(ns ^:no-doc athens.features.provisioning.impl.photos
  "The photos of the people of a directory."
  (:require
    [athens.features.accounts.core             :as accounts]
    [athens.features.provisioning.impl.refusal :as refusal]
    [athens.lib.photo.core                     :as photo])
  (:import
    (java.security
      MessageDigest)
    (java.util
      HexFormat)))


(defn- id-of
  "Of the picture as the directory has it, so that only a new one is made small."
  [^bytes picture]
  (some->> picture (.digest (MessageDigest/getInstance "SHA-256")) (.formatHex (HexFormat/of))))


(defn follow!
  "Gives everyone the photo that they have in the directory. `uid-of` gives the uid of an
  account by the id of the person. Returns the refusals, as `refusal/each` does."
  [store {:keys [new-photos!]} uid-of people]
  (let [before  (accounts/photo-ids store)
        changed (volatile! [])
        refused (refusal/each
                  people :id
                  (fn [{:keys [id] picture :photo}]
                    (let [uid (uid-of id)
                          new (id-of picture)]
                      (when (and uid (not= new (before uid)))
                        (let [jpeg (some-> picture photo/small)]
                          (when (or jpeg (before uid))
                            (accounts/put-photo! store uid (when jpeg {:id new :jpeg jpeg}))
                            (vswap! changed conj uid))
                          (when (and picture (not jpeg))
                            (refusal/fail! :invalid "Athens cannot read the photo of this person. It has to be a JPEG of at most 50 million pixels.")))))))]
    (when (seq @changed)
      (new-photos! store @changed))
    refused))
