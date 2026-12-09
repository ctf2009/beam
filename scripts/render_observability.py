from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

image = Image.new('RGB', (1250, 1020), '#f8fafc')
draw = ImageDraw.Draw(image)
font = ImageFont.truetype('C:/Windows/Fonts/segoeui.ttf', 23)
heading = ImageFont.truetype('C:/Windows/Fonts/segoeuib.ttf', 29)
draw.text((40, 22), 'beam: search history and concurrent discovery', font=heading, fill='#14263b')

def box(x, y, width, title, detail):
    draw.rounded_rectangle((x, y, x + width, y + 100), radius=12, fill='white', outline='#496c95', width=2)
    draw.text((x + 18, y + 15), title, font=heading, fill='#14263b')
    draw.text((x + 18, y + 60), detail, font=font, fill='#334155')

def arrow(x, y, end_x, end_y):
    draw.line((x, y, end_x, end_y), fill='#496c95', width=3)
    draw.polygon([(end_x, end_y), (end_x - 7, end_y - 12), (end_x + 7, end_y - 12)], fill='#496c95')

box(240, 85, 770, 'Stremio episode request', 'Authenticate configuration and check private/shared caches')
arrow(625, 185, 625, 230)
box(240, 230, 770, 'Cache miss: resolve Cinemeta metadata', 'A usable content-cache hit skips metadata and discovery')
arrow(625, 330, 325, 395)
arrow(625, 330, 925, 395)
box(45, 395, 560, 'Episode query', 'Indexer Cache -> Prowlarr if needed')
box(645, 395, 560, 'Season query', 'Indexer Cache -> Prowlarr if needed')
arrow(325, 495, 625, 575)
arrow(925, 495, 625, 575)
box(240, 575, 770, 'Provider resolution and matching', 'Existing cached-only flow; four Premiumize file workers')
arrow(625, 675, 625, 715)
box(240, 715, 770, 'Record one search and return requested streams', 'Encrypted SQLite history; bounded retention; admin-only UI')
draw.text((65, 855), 'Discovery: two global slots, concurrent queries, 30-second budget per query.', font=font, fill='#14263b')
draw.text((65, 900), 'History: title/video ID, outcome, cache decisions, stage timings and counts.', font=font, fill='#14263b')
draw.text((65, 945), 'No credentials or playback URLs are stored in search history.', font=font, fill='#14263b')
image.save(Path(__file__).resolve().parents[1] / 'docs/diagrams/search-history-concurrency.png')
