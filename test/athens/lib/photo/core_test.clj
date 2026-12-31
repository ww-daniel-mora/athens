(ns athens.lib.photo.core-test
  (:require
    [athens.lib.photo.core :as photo]
    [clojure.test          :refer [deftest is testing]])
  (:import
    (java.awt
      Color)
    (java.awt.image
      BufferedImage)
    (java.io
      ByteArrayInputStream
      ByteArrayOutputStream)
    (java.nio
      ByteBuffer)
    (javax.imageio
      ImageIO)))


(defn- picture
  "A file with bands from left to right, each of a color, and `:wide` and `:high` pixels."
  [colors {:keys [wide high kind] :or {kind "jpg"}}]
  (let [image (BufferedImage. wide high BufferedImage/TYPE_INT_RGB)
        band  (/ wide (count colors))
        out   (ByteArrayOutputStream.)]
    (doseq [x (range wide), y (range high)]
      (.setRGB image x y (.getRGB ^Color (nth colors (int (/ x band))))))
    (ImageIO/write image ^String kind out)
    (.toByteArray out)))


(defn- turned
  "The JPEG with a note of the camera (Exif) on how to turn it, and with `text` in it."
  [^bytes jpeg orientation ^String text]
  (let [note (.getBytes text)
        size (+ 2 6 8 2 12 4 (alength note))
        exif (doto (ByteBuffer/allocate (+ 2 size))
               (.putShort (unchecked-short 0xFFE1)) (.putShort size)
               (.put (.getBytes "Exif")) (.put (byte 0)) (.put (byte 0))
               (.put (.getBytes "MM")) (.putShort 42) (.putInt 8)
               (.putShort 1) (.putShort 0x0112) (.putShort 3) (.putInt 1) (.putShort orientation) (.putShort 0)
               (.putInt 0) (.put note))]
    (byte-array (concat (take 2 jpeg) (.array exif) (drop 2 jpeg)))))


(defn- image
  ^BufferedImage [^bytes file]
  (ImageIO/read (ByteArrayInputStream. file)))


(defn- color-at
  "The nearest of a few colors, as a JPEG changes them a little."
  [^BufferedImage image x y]
  (let [at    (Color. (.getRGB image x y))
        parts (juxt #(.getRed ^Color %) #(.getGreen ^Color %) #(.getBlue ^Color %))]
    (key (apply min-key (fn [[_ c]] (reduce + (map #(abs (- %1 %2)) (parts c) (parts at))))
                {:red Color/RED :green Color/GREEN :blue Color/BLUE :white Color/WHITE :black Color/BLACK}))))


(deftest a-small-picture
  (testing "is a square JPEG, from a large or a tiny one"
    (doseq [shape [{:wide 600 :high 400} {:wide 300 :high 900} {:wide 20 :high 30} {:wide 400 :high 400 :kind "png"}]]
      (let [small (photo/small (picture [Color/RED] shape))]
        (is (= [-1 -40 -1] (take 3 small)) (pr-str shape))
        (is (= [photo/size photo/size :red] ((juxt #(.getWidth ^BufferedImage %) #(.getHeight ^BufferedImage %) #(color-at % 90 90)) (image small)))
            (pr-str shape)))))
  (testing "is the middle"
    (let [small (image (photo/small (picture [Color/RED Color/GREEN Color/BLUE] {:wide 900 :high 300})))]
      (is (= [:green :green :green] (map #(color-at small % 90) [6 96 185])))))
  (testing "is upright, as the camera said"
    (let [file  (picture [Color/RED Color/BLUE] {:wide 400 :high 400})
          sides (fn [file] (let [small (image (photo/small file))] (map (fn [[x y]] (color-at small x y)) [[10 96] [96 10] [180 96] [96 180]])))]
      (is (= [:red :blue] (take-nth 2 (sides (turned file 1 "")))))
      (is (= [:blue :red] (take-nth 2 (sides (turned file 3 "")))))
      (is (= [:red :blue] (take-nth 2 (rest (sides (turned file 6 ""))))))
      (is (= [:blue :red] (take-nth 2 (rest (sides (turned file 8 ""))))))))
  (testing "says nothing else that the file said"
    (let [file (turned (picture [Color/RED] {:wide 300 :high 300}) 1 "taken at home")
          has? #(.contains (String. ^bytes % "ISO-8859-1") "taken at home")]
      (is (has? file))
      (is (not (has? (photo/small file)))))))


(deftest what-is-no-picture
  (testing "is nil"
    (let [file (picture [Color/RED] {:wide 300 :high 300})]
      (doseq [[what bytes] {"nothing"  (byte-array 0)
                            "a text"   (.getBytes "hello, this is no picture")
                            "a start"  (byte-array (take 30 file))
                            "a web page" (.getBytes "<svg xmlns='http://www.w3.org/2000/svg'/>")}]
        (is (nil? (photo/small bytes)) what))))
  (testing "is also one that says it is huge, though the file is small"
    (let [file (picture [Color/RED] {:wide 300 :high 300})
          at   (first (filter #(= [-1 -64] [(aget ^bytes file %) (aget ^bytes file (inc %))]) (range (dec (alength ^bytes file)))))
          says (fn [high wide] (let [b (aclone ^bytes file)] (.. (ByteBuffer/wrap b) (position (int (+ at 5))) (putShort (unchecked-short high)) (putShort (unchecked-short wide))) b))]
      (is (some? (photo/small (says 300 300))))
      (is (some? (photo/small (says 300 600))) "Java shows what there is of it")
      (is (nil? (photo/small (says 7100 7100)))))))
