"""Render the TorBox execution diagram (requires Pillow)."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

image = Image.new("RGB", (1500, 1220), "#f6f8fc")
draw = ImageDraw.Draw(image)


def font(size):
    for name in ("DejaVuSans.ttf", "segoeui.ttf"):
        try:
            return ImageFont.truetype(name, size)
        except OSError:
            pass
    raise RuntimeError("Install DejaVu Sans or Segoe UI to render the diagram")


def box(x, y, width, height, text, fill="#e5efff"):
    draw.rounded_rectangle((x, y, x + width, y + height), radius=16,
                           fill=fill, outline="#55759a", width=2)
    lines = text.split("\n")
    top = y + (height - len(lines) * 32) / 2
    for line in lines:
        draw.text((x + width / 2, top), line, font=font(23), fill="#18344e", anchor="mt")
        top += 32


def arrow(x1, y1, x2, y2):
    draw.line((x1, y1, x2, y2), fill="#426c93", width=4)
    draw.polygon([(x2, y2), (x2 - 7, y2 - 12), (x2 + 7, y2 - 12)], fill="#426c93")


draw.text((750, 28), "TorBox: bounded concurrency and fresh inventory reuse",
          font=font(34), fill="#18344e", anchor="mt")
draw.text((750, 78), "Local implementation - deployment and live acceptance remain separate",
          font=font(21), fill="#586c82", anchor="mt")
box(260, 125, 980, 100, "Authenticate, check Beam caches, resolve metadata / discovery\nValidate release candidates, then check TorBox cached hashes")
draw.text((750, 245), "Independent candidate chains overlap; at most 3 workers per request",
          font=font(23), fill="#18344e", anchor="mt")
box(65, 295, 650, 80, "A: account-ID mapping MISS")
box(785, 295, 650, 80, "B: account-ID mapping MISS")
arrow(390, 375, 390, 410)
arrow(1110, 375, 1110, 410)
box(65, 410, 650, 105, "Scan account pages for the hash of A\nCompleted scan establishes A is absent")
box(785, 410, 650, 105, "Scan account pages for the hash of B\nMatching row includes ID + files + readiness")
arrow(390, 515, 390, 550)
arrow(1110, 515, 1110, 550)
box(65, 550, 650, 100, "Attach A with add_only_if_cached=true\nNo queued mode; no uncached transfer", "#fff0d9")
box(785, 550, 650, 100, "Validate and reuse that row directly\nNo attachment; no duplicate targeted GET", "#dff4e8")
arrow(390, 650, 390, 685)
arrow(1110, 650, 1110, 685)
box(65, 685, 650, 100, "GET inventory using the new torrent ID\nValidate flags, file IDs, paths and sizes")
box(785, 685, 650, 100, "Save encrypted account-ID mapping\nMatch eligible video files")
arrow(390, 785, 390, 820)
box(65, 820, 650, 80, "Save account-ID mapping; match files")
draw.line((1110, 785, 1110, 930), fill="#426c93", width=4)
draw.line((390, 900, 390, 930), fill="#426c93", width=4)
draw.line((390, 930, 1110, 930), fill="#426c93", width=4)
arrow(750, 930, 750, 955)
box(260, 955, 980, 95, "Combine matches; apply preferences, ranking and caps\nRequest selected file IDs; independent link batches overlap")
arrow(750, 1050, 750, 1080)
box(260, 1080, 980, 95, "Assemble in candidate order; cache complete results; return to Stremio\nEvery HTTP call shares the credential-wide limit (default 3)", "#dff4e8")
image.save(Path(__file__).resolve().parents[1] / "docs/diagrams/torbox-operations.png")
