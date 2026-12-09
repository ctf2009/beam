"""Render source-checked architecture diagrams for BookStack; edit this file to update."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
import math

OUT = Path(__file__).resolve().parents[1] / 'docs/diagrams'
FONT = ImageFont.truetype('C:/Windows/Fonts/segoeui.ttf', 24)
BOLD = ImageFont.truetype('C:/Windows/Fonts/segoeuib.ttf', 27)
TITLE = ImageFont.truetype('C:/Windows/Fonts/segoeuib.ttf', 36)
INK = '#18334b'

def canvas(title, subtitle, height):
    im = Image.new('RGB', (1600, height), '#f5f8fc')
    d = ImageDraw.Draw(im)
    d.text((45, 25), title, font=TITLE, fill=INK)
    d.text((45, 80), subtitle, font=FONT, fill='#486079')
    return im, d

def box(d, x, y, w, title, lines, color='#ffffff'):
    h = 65 + 34 * len(lines)
    d.rounded_rectangle((x,y,x+w,y+h), radius=12, fill=color, outline='#7894af', width=2)
    title_font = BOLD if d.textlength(title, font=BOLD) < w-32 else ImageFont.truetype('C:/Windows/Fonts/segoeuib.ttf', 23)
    d.text((x+18,y+12), title, font=title_font, fill=INK)
    for i,line in enumerate(lines):
        assert d.textlength(line,font=FONT) < w-32, line
        d.text((x+18,y+54+34*i),line,font=FONT,fill=INK)
    return h

def arrow(d, pts, label=None, at=None):
    d.line(pts,fill='#42698b',width=3)
    x,y=pts[-1]; px,py=pts[-2]; a=math.atan2(y-py,x-px)
    d.polygon([(x,y),(x-14*math.cos(a-.45),y-14*math.sin(a-.45)),(x-14*math.cos(a+.45),y-14*math.sin(a+.45))],fill='#42698b')
    if label:
        x,y=at; b=d.textbbox((x,y),label,font=FONT)
        d.rectangle((b[0]-4,b[1]-3,b[2]+4,b[3]+3),fill='#f5f8fc')
        d.text((x,y),label,font=FONT,fill=INK)

im,d=canvas('beam | component map','Arrows show calls or access. Boxes inside the boundary run in the Spring application.',1370)
d.rounded_rectangle((25,305,1575,1190),radius=16,outline='#8fa2b8',width=3)
d.text((45,315),'Spring Boot / Kotlin',font=BOLD,fill=INK)
box(d,75,140,650,'Stremio',['URL key + configuration ID','Manifest and stream requests'], '#e6f1ff')
box(d,875,140,650,'React admin / user UI',['Session + MFA; CSRF on mutations','Accounts, configurations, caches, history'], '#e6f1ff')
arrow(d,[(400,273),(400,370)])
arrow(d,[(1200,273),(1200,370)])
box(d,75,370,650,'AddonController → PlaybackService',['Authenticate user/configuration ownership','Select StreamProvider by configured provider'])
box(d,875,370,650,'Web controllers and security',['Manage users, encrypted credentials and policy','Admin-only history / telemetry / cache controls'])
arrow(d,[(400,503),(400,555)])
box(d,75,555,650,'StreamProvider → PremiumizeStreamProvider',['Owns cached-only resolution and provider calls','ProviderCaches owns Torrent / User Torrent Cache'], '#e7f6f0')
arrow(d,[(725,620),(875,620)])
box(d,875,555,650,'ContentMatchers → StreamPresentation',['Validate movie / episode / single-season pack','Apply preferences, deduplicate, cap and format'])
arrow(d,[(400,688),(400,745)])
box(d,75,745,650,'CandidateDiscovery → ProwlarrCandidateDiscovery',['MetadataResolver → Cinemeta adapter','DiscoveryExecution → DiscoveryService → Prowlarr'])
box(d,875,745,650,'SearchHistory + BeamTelemetry',['One encrypted history entry per playback request','Stage timings, cache decisions and counters'])
arrow(d,[(1200,878),(1200,945)])
arrow(d,[(400,878),(400,945)])
box(d,75,945,650,'External calls from adapters',['Cinemeta: metadata; Prowlarr: candidate torrents','PremiumizeApi: cache availability and directdl'], '#fff2dc')
box(d,875,945,650,'SQLite WAL + in-memory telemetry',['Users/configs; Metadata / Indexer Cache','Torrent / User Torrent Cache; encrypted history'])
d.text((60,1120),'Provider resolution emits telemetry; SearchHistory wraps the playback request. Storage is shared infrastructure.',font=FONT,fill=INK)
box(d,75,1230,1450,'Outside the application',['Prowlarr → indexers (FlareSolverr only when configured/needed). Stremio → provider CDN for video.'], '#fff2dc')
im.save(OUT/'beam-components.png')

im,d=canvas('beam | cache hit and miss paths','Example: Stremio requests series / tt0944947:1:2. Each cache is consulted only when needed.',1660)
box(d,90,145,900,'1. Authenticate and load configuration',['Resolve current user, provider credentials and preferences'])
arrow(d,[(540,244),(540,285)])
box(d,90,285,900,'2. User Torrent Cache',['Read private, version-compatible streams for this user/config/video'], '#e7f6f0')
arrow(d,[(990,335),(1120,335)],'HIT',(1010,300))
box(d,1120,285,400,'Return streams',['No upstream calls','History still recorded'], '#e6f1ff')
arrow(d,[(540,384),(540,445)],'MISS',(555,400))
box(d,90,445,900,'3. Torrent Cache',['Read shared title/episode context + validated candidate references'], '#e7f6f0')
arrow(d,[(990,495),(1060,495),(1060,1050),(990,1050)],'HIT: skip discovery',(1090,670))
arrow(d,[(540,544),(540,605)],'MISS',(555,560))
box(d,90,605,900,'4. Metadata Cache',['HIT: use Beam title + requested episode metadata','MISS: call Cinemeta, map response and populate metadata'], '#e7f6f0')
arrow(d,[(540,738),(540,795)])
box(d,90,795,900,'5. Indexer Cache — one entry per search query',['HIT: reuse candidate results. MISS: query Prowlarr and cache','Movie: one query. Series: episode + season queries concurrently'], '#e7f6f0')
arrow(d,[(540,928),(540,995)])
box(d,90,995,900,'6. Validate candidates → Premiumize',['Batch cache check for eligible hashes; discard unavailable hashes','directdl per cached hash → validate and match returned files'], '#fff2dc')
arrow(d,[(540,1128),(540,1180)])
box(d,90,1180,900,'7. Group matches by movie / full episode ID',['Apply size, source, resolution and per-resolution result limits','Complete results: save shared references + private stream entries'])
arrow(d,[(540,1313),(540,1370)])
box(d,90,1370,900,'8. Record history and return requested streams',['Stremio receives JSON containing playable provider URLs','When selected, Stremio reads media directly from the provider'], '#e6f1ff')
d.text((90,1540),'A hit means unexpired and compatible with the current cache version. No shared cache holds private links.',font=FONT,fill=INK)
d.text((90,1580),'Failure/unknown availability is not a cache hit. Partial results may be returned without saving assembled caches.',font=FONT,fill=INK)
im.save(OUT/'beam-cache-flow.png')

im,d=canvas('beam | episode and season-pack data flow','Worked example: tt0944947:1:2. All caches miss initially. A and B are illustrative torrent hashes.',1480)
xs=[145,490,860,1220,1480]
names=['Stremio','beam','Cinemeta','Prowlarr','Premiumize']
for x,n in zip(xs,names):
    d.text((x-d.textlength(n,font=BOLD)/2,140),n,font=BOLD,fill=INK)
    d.line((x,185,x,1250),fill='#b7c6d6',width=2)
def msg(a,b,y,text):
    arrow(d,[(xs[a],y),(xs[b],y)])
    d.text((min(xs[a],xs[b])+12,y-36),text,font=FONT,fill=INK)
msg(0,1,235,'GET stream / series / tt0944947:1:2')
msg(1,2,325,'GET meta / series / tt0944947.json')
msg(2,1,395,'Series + episode list → Metadata Cache')
msg(1,3,490,'Episode query and season query: concurrent')
msg(3,1,565,'Candidates A, B, ... → separate Indexer Cache entries')
msg(1,4,660,'cache/check: eligible hashes [A, B, ...] with current credential')
msg(4,1,735,'Cached subset: [A, B]')
msg(1,4,830,'directdl(A), directdl(B): separate calls; up to four file workers')
msg(4,1,905,'Each response: content[] with file path, size and private link')
box(d,310,970,1100,'Match every eligible file, then group across all returned torrents',['tt0944947:1:1 → [A/file1, B/file1]     tt0944947:1:2 → [A/file2, B/file2]','Validate against known episodes; reject ambiguous or unsupported matches','Save each episode separately when upstream work is complete'], '#e7f6f0')
msg(1,0,1210,'Return only S01E02 streams; record this request in history')
box(d,75,1300,1450,'Next request: S01E01',['The User Torrent Cache may now answer directly. Multiple files alone do not prove a season pack.','Only validated single-season pack matches seed sibling episodes; no uncached transfer is created.'], '#e6f1ff')
im.save(OUT/'beam-pack-sequence.png')
