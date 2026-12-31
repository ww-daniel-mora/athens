(ns athens.lib.photo.core
  "Makes a picture of a person small enough to show beside their name."
  (:import
    (java.io
      ByteArrayInputStream
      ByteArrayOutputStream
      IOException)
    (javax.imageio
      ImageIO
      ImageReader)
    (net.coobird.thumbnailator
      Thumbnails)
    (net.coobird.thumbnailator.geometry
      Positions)))


(set! *warn-on-reflection* true)


(def size
  "How many pixels wide and high a small picture is."
  192)


(def ^:private most-pixels
  "A small file can say that it is huge, and would fill the memory."
  50000000)


(defn- pixels
  "How many pixels the file says it has, or nil when it is no picture. Reads only its start."
  [^bytes picture]
  (with-open [in (ImageIO/createImageInputStream (ByteArrayInputStream. picture))]
    (when-some [^ImageReader reader (first (iterator-seq (ImageIO/getImageReaders in)))]
      (try
        (.setInput reader in true true)
        (* (long (.getWidth reader 0)) (long (.getHeight reader 0)))
        (finally (.dispose reader))))))


(defn small
  "Returns the picture as a small square JPEG, a byte array. It is the middle of `picture`, the
  bytes of a file, turned upright as the camera said. Nothing else that the file says, such as
  where the picture was taken, is in it. Returns nil when the bytes are no picture that Java
  can read, or one of more than 50 million pixels."
  ^bytes [^bytes picture]
  (try
    (when (some-> (pixels picture) (<= most-pixels))
      (let [out (ByteArrayOutputStream.)]
        (-> (Thumbnails/of ^"[Ljava.io.InputStream;" (into-array java.io.InputStream [(ByteArrayInputStream. picture)]))
            (.crop Positions/CENTER)
            (.size size size)
            (.outputFormat "jpg")
            (.outputQuality 0.85)
            (.toOutputStream out))
        (.toByteArray out)))
    ;; What a broken file makes the reader throw is not only an IOException.
    (catch IOException _ nil)
    (catch RuntimeException _ nil)))
