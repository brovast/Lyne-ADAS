Bundled weights (real .tflite files, paths in com.lyne.adas.l1.config.AdasConfig):

  object_yolov8n_int8.tflite        Tier A/B object detector (YOLOv8n, INT8)
  object_yolov8n_nano_int8.tflite   Tier C object detector (smaller imgsz)
  drivable_twinlite.tflite          Tier A/B drivable-area segmentation (green carpet + LDW)
  sign_mobilenetv3_int8.tflite      traffic sign classifier (TSR)

Optional - NOT bundled:

  lane_ufld_int8.tflite             Tier A/B lane model
  lane_ufld_nano_int8.tflite        Tier C lane model

  Without these two files lane departure runs on the classical CV path
  (LaneLineCore + DrivableAreaDetector). Dropping a compatible export here
  switches it to the model path with no code change.

Label files (already present): object_labels.txt, sign_labels.txt

A missing or unloadable model never crashes the app: object -> stub,
lane -> classical, sign -> stub. Enable INJECT in the HUD to exercise the
alert path without any perception at all.

Full contract, input shapes, quantization and conversion scripts: see /models/README.md
at the project root.
