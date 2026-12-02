from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
import markdown
root=Path(__file__).resolve().parents[1]
image=Image.new("RGB",(1500,960),"#f8fafc")
d=ImageDraw.Draw(image)
font=ImageFont.truetype("C:/Windows/Fonts/segoeui.ttf",22)
small=ImageFont.truetype("C:/Windows/Fonts/segoeui.ttf",18)
bold=ImageFont.truetype("C:/Windows/Fonts/segoeuib.ttf",28)
d.text((35,20),"Beam provider boundary — deployed locally",font=bold,fill="#0f172a")
xs=[110,420,750,1080,1380]
names=["Stremio","Beam HTTP / playback","StreamProvider","Provider caches","Discovery / API"]
for x,name in zip(xs,names):
 d.text((x-d.textbbox((0,0),name,font=small)[2]/2,85),name,font=small,fill="#0f172a")
 d.line((x,120,x,875),fill="#cbd5e1",width=2)
def arrow(a,b,y,label):
 x1,x2=xs[a],xs[b]
 d.line((x1,y,x2,y),fill="#2563eb",width=3)
 sign=1 if x2>x1 else -1
 d.polygon([(x2,y),(x2-sign*12,y-6),(x2-sign*12,y+6)],fill="#2563eb")
 d.text((min(x1,x2)+12,y-27),label,font=small,fill="#0f172a")
def note(y,text):
 d.rounded_rectangle((35,y,1465,y+44),8,fill="#e2e8f0")
 d.text((48,y+8),text,font=small,fill="#334155")
arrow(0,1,165,"GET stream/movie/tt0133093.json; authenticate and load configuration")
arrow(1,2,225,"resolve(video, configuration)")
arrow(2,3,285,"Read User Torrent Cache")
note(310,"HIT: provider returns private streams immediately. MISS: continue below. All cache reads check freshness and revision.")
arrow(2,3,400,"Read Torrent Cache")
note(425,"Shared HIT: skip discovery, but check provider availability and obtain this user's links. Shared MISS: discover candidates.")
arrow(2,4,515,"Discovery: metadata + Indexer Cache / Prowlarr")
arrow(2,4,580,"Premiumize: cache/check eligible hashes")
arrow(2,4,645,"Premiumize: directdl for each selected cached hash")
note(670,"Provider matches files and applies preferences. Save shared facts without URLs and encrypted private streams only when complete.")
arrow(2,3,760,"Save eligible cache entries")
arrow(2,1,820,"StreamResult")
arrow(1,0,880,"Check configuration revision; return streams JSON")
d.text((35,922),"Calls behind StreamProvider are implementation details; another provider may use a different sequence.",font=small,fill="#475569")
out=root/"docs"/"provider-architecture.png"
image.save(out)
html=markdown.markdown((root/"docs"/"provider-architecture.md").read_text(encoding="utf-8"),extensions=["tables","fenced_code"])
html=html[html.index("</h1>")+5:]
(root/"docs"/"provider-architecture.html").write_text(html,encoding="utf-8")
print(out)

