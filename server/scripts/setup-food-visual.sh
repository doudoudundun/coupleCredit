#!/usr/bin/env bash
set -euo pipefail

SERVER_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
RUNTIME="$SERVER_ROOT/.food-visual"
REVISION="1cf49585c39567bfc49e991ab8eb31f491ad4877"
BASE="https://huggingface.co/yunyangx/EfficientSAM/resolve/$REVISION"

command -v uv >/dev/null || { echo "需要 uv（不会修改系统 Python）" >&2; exit 1; }
[ -x "$RUNTIME/venv/bin/python" ] || uv venv "$RUNTIME/venv" --python 3.12
uv pip install --python "$RUNTIME/venv/bin/python" \
  'numpy>=1.26,<3' 'onnxruntime==1.24.2' \
  'opencv-python-headless==4.11.0.86' 'pillow>=11,<13'
uv pip install --python "$RUNTIME/venv/bin/python" --no-deps 'samexporter==0.5.0'

mkdir -p "$RUNTIME/models" "$RUNTIME/fonts"
fetch() {
  local url="$1" output="$2"
  [ -s "$output" ] || curl --fail --location --show-error --silent --retry 2 "$url" -o "$output"
}
fetch "$BASE/efficientsam_ti_encoder.onnx" "$RUNTIME/models/efficientsam_ti_encoder.onnx"
fetch "$BASE/efficientsam_ti_decoder.onnx" "$RUNTIME/models/efficientsam_ti_decoder.onnx"
fetch "https://raw.githubusercontent.com/notofonts/noto-cjk/main/Sans/OTF/SimplifiedChinese/NotoSansCJKsc-Regular.otf" \
  "$RUNTIME/fonts/NotoSansCJKsc-Regular.otf"

if command -v shasum >/dev/null; then
  shasum -a 256 "$RUNTIME/models/"*.onnx "$RUNTIME/fonts/NotoSansCJKsc-Regular.otf"
else
  sha256sum "$RUNTIME/models/"*.onnx "$RUNTIME/fonts/NotoSansCJKsc-Regular.otf"
fi
"$RUNTIME/venv/bin/python" - <<PY
from samexporter.efficient_sam_onnx import EfficientSAMONNX
EfficientSAMONNX("$RUNTIME/models/efficientsam_ti_encoder.onnx", "$RUNTIME/models/efficientsam_ti_decoder.onnx", providers="cpu")
print("food visual runtime OK")
PY
