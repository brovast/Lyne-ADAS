#!/usr/bin/env python3
"""Export YOLOv8s @640 to FP16 TFLite for the S (狂暴) tier, on Windows or Linux.

This is the model behind TierProfile.TIER_S.objectProfile: YOLOv8s, 640 input, letterboxed, decoded
with per-class confidence floors. It mirrors what Zyra-ADAS runs (same backbone, same input size,
same FP16 precision), in the format Lyne's LiteRT pipeline loads.

Why not `ultralytics export`? Since 8.4 the LiteRT/tflite exporter asserts Linux-x86/macOS, so this
goes the long way round: ONNX -> TensorFlow SavedModel (onnx2tf) -> TFLite with fp16 weights.

Requirements (a throwaway venv is fine):
  uv venv .venv --python 3.12
  uv pip install ultralytics 'tensorflow>=2.16,<2.18' 'onnx<1.18' 'ml_dtypes<0.6' numpy==1.26.4 \
                 onnx2tf onnx-graphsurgeon sng4onnx tf-keras==2.17.* onnxruntime ai-edge-litert onnxslim

Usage:
  python models/convert/export_yolov8s_fp16.py --weights yolov8s.pt \
      --out app/src/main/assets/models/object_yolov8s_coco_fp16.tflite --verify-image bus.jpg
"""
import argparse
import shutil
from pathlib import Path


COCO_NAMES = [
    'person', 'bicycle', 'car', 'motorcycle', 'airplane', 'bus', 'train', 'truck', 'boat',
    'traffic light', 'fire hydrant', 'stop sign', 'parking meter', 'bench', 'bird', 'cat', 'dog',
    'horse', 'sheep', 'cow', 'elephant', 'bear', 'zebra', 'giraffe', 'backpack', 'umbrella',
    'handbag', 'tie', 'suitcase', 'frisbee', 'skis', 'snowboard', 'sports ball', 'kite',
    'baseball bat', 'baseball glove', 'skateboard', 'surfboard', 'tennis racket', 'bottle',
    'wine glass', 'cup', 'fork', 'knife', 'spoon', 'bowl', 'banana', 'apple', 'sandwich', 'orange',
    'broccoli', 'carrot', 'hot dog', 'pizza', 'donut', 'cake', 'chair', 'couch', 'potted plant',
    'bed', 'dining table', 'toilet', 'tv', 'laptop', 'mouse', 'remote', 'keyboard', 'cell phone',
    'microwave', 'oven', 'toaster', 'sink', 'refrigerator', 'book', 'clock', 'vase', 'scissors',
    'teddy bear', 'hair drier', 'toothbrush',
]


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument('--weights', required=True, help='yolov8s.pt (COCO)')
    ap.add_argument('--imgsz', type=int, default=640)
    ap.add_argument('--work', default='models/export-work')
    ap.add_argument('--out', required=True)
    ap.add_argument('--verify-image', default=None, help='optional photo to decode end-to-end')
    a = ap.parse_args()

    work = Path(a.work)
    work.mkdir(parents=True, exist_ok=True)

    from ultralytics import YOLO
    m = YOLO(a.weights)
    if len(m.names) != 80:
        raise SystemExit(f'expected COCO-80 classes, got {len(m.names)}')
    print(f'weights={a.weights} classes=80 task={m.task}', flush=True)

    print('exporting ONNX ...', flush=True)
    onnx_path = Path(m.export(format='onnx', imgsz=a.imgsz, opset=12, simplify=True, dynamic=False))
    print(f'onnx: {onnx_path} ({onnx_path.stat().st_size / 1e6:.1f} MB)', flush=True)

    # onnx2tf's bundled validation sample is a pickled .npy that numpy 1.26 refuses to unpickle. A zero
    # input keeps the conversion path identical; the model is verified on a real photo at the end.
    import numpy as np
    import onnx2tf.onnx2tf as _o2t
    _zeros = np.zeros((1, 3, a.imgsz, a.imgsz), dtype=np.float32)
    _o2t.download_test_image_data = lambda *args, **kwargs: _zeros

    saved = work / 'saved'
    if saved.exists():
        shutil.rmtree(saved)
    print('onnx2tf ...', flush=True)
    import onnx2tf
    onnx2tf.convert(
        input_onnx_file_path=str(onnx_path),
        output_folder_path=str(saved),
        output_signaturedefs=True,
        copy_onnx_input_output_names_to_tflite=True,
        optimization_for_gpu_delegate=True,
    )

    import tensorflow as tf
    print('converting to fp16 tflite ...', flush=True)
    conv = tf.lite.TFLiteConverter.from_saved_model(str(saved))
    conv.optimizations = [tf.lite.Optimize.DEFAULT]
    conv.target_spec.supported_types = [tf.float16]
    tflite = conv.convert()

    out = Path(a.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_bytes(tflite)
    print(f'wrote {out} ({out.stat().st_size / 1e6:.1f} MB)', flush=True)

    it = tf.lite.Interpreter(model_path=str(out))
    it.allocate_tensors()
    inp = it.get_input_details()[0]
    outp = it.get_output_details()[0]
    print('input ', inp['shape'], inp['dtype'], flush=True)
    print('output', outp['shape'], outp['dtype'], flush=True)
    if list(inp['shape'])[1] != a.imgsz:
        raise SystemExit(f'bad input shape {inp["shape"]}')
    shp = list(outp['shape'])
    if shp[0] != 1 or (shp[1] != 84 and shp[2] != 84):
        raise SystemExit(f'bad output shape {shp}; the decoder needs [1,84,N] or [1,N,84]')
    print('OK: shapes match ObjectDetector', flush=True)

    if a.verify_image:
        verify(out, a.verify_image, a.imgsz)


def verify(model: Path, image_path: str, imgsz: int) -> None:
    """Letterbox a real photo, run the tflite, decode with the same rules ObjectDetector uses."""
    import numpy as np
    from PIL import Image
    import tensorflow as tf

    src = Image.open(image_path).convert('RGB')
    w, h = src.size
    s = min(imgsz / w, imgsz / h)
    nw, nh = round(w * s), round(h * s)
    px, py = (imgsz - nw) // 2, (imgsz - nh) // 2
    canvas = Image.new('RGB', (imgsz, imgsz), (114, 114, 114))
    canvas.paste(src.resize((nw, nh), Image.BILINEAR), (px, py))
    x = (np.asarray(canvas, dtype=np.float32) / 255.0)[None, ...]

    it = tf.lite.Interpreter(model_path=str(model))
    it.allocate_tensors()
    inp, outp = it.get_input_details()[0], it.get_output_details()[0]
    it.set_tensor(inp['index'], x)
    it.invoke()
    y = np.squeeze(it.get_tensor(outp['index']))
    if y.shape[0] != 84:
        y = y.T
    scores = y[4:, :]
    cls, conf = scores.argmax(axis=0), scores.max(axis=0)
    shown = 0
    for i in np.argsort(-conf):
        if conf[i] < 0.25:
            continue
        cx, cy, bw, bh = (float(v) for v in y[:4, i])
        if max(cx, cy, bw, bh) > 1.5:  # export emits input pixels
            cx, cy, bw, bh = cx / imgsz, cy / imgsz, bw / imgsz, bh / imgsz
        x1 = (cx - bw / 2) * imgsz; x2 = (cx + bw / 2) * imgsz
        y1 = (cy - bh / 2) * imgsz; y2 = (cy + bh / 2) * imgsz
        ux1, ux2 = (x1 - px) / (s * w), (x2 - px) / (s * w)
        uy1, uy2 = (y1 - py) / (s * h), (y2 - py) / (s * h)
        print(f'  {COCO_NAMES[int(cls[i])]:12s} {conf[i]:.3f} box=({ux1:+.3f},{uy1:+.3f})-({ux2:+.3f},{uy2:+.3f})', flush=True)
        shown += 1
        if shown >= 6:
            break
    if shown == 0:
        raise SystemExit('no detections above 0.25 on a real photo: decode/output layout is wrong')


if __name__ == '__main__':
    main()
