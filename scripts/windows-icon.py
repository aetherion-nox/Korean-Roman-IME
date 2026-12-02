"""Render the shared Android vector as a Windows ICO and Swing PNG."""
from pathlib import Path
import xml.etree.ElementTree as ET
from PIL import Image, ImageDraw, ImageChops
from svgpathtools import parse_path

root = Path(__file__).resolve().parents[1]
ns = "{http://schemas.android.com/apk/res/android}"
vector = ET.parse(root / "app/src/main/res/drawable/ic_keyboard.xml").getroot()
size = 768
canvas = Image.new("RGBA", (size, size))
scale = size / float(vector.attrib[ns + "viewportWidth"])
for node in vector.findall("path"):
    mask = Image.new("1", canvas.size)
    for subpath in parse_path(node.attrib[ns + "pathData"]).continuous_subpaths():
        points = []
        for segment in subpath:
            steps = max(2, min(500, int(segment.length() * scale / 2)))
            points.extend((segment.point(i / steps).real * scale, segment.point(i / steps).imag * scale)
                          for i in range(steps + 1))
        layer = Image.new("1", canvas.size)
        ImageDraw.Draw(layer).polygon(points, fill=1)
        mask = ImageChops.logical_xor(mask, layer) if node.get(ns + "fillType") == "evenOdd" else ImageChops.logical_or(mask, layer)
    canvas.paste(node.attrib[ns + "fillColor"], (0, 0, size, size), mask)
image = canvas.resize((256, 256), Image.Resampling.LANCZOS)
image.save(root / "windows/ime.png")
image.save(root / "windows/ime.ico", sizes=[(16,16), (24,24), (32,32), (48,48), (64,64), (128,128), (256,256)])
