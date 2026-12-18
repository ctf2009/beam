from pathlib import Path
from PIL import Image,ImageDraw,ImageFont
out=Path('docs/diagrams');out.mkdir(exist_ok=True)
def f(n):
 for face in ('DejaVuSans.ttf','segoeui.ttf'):
  try:return ImageFont.truetype(face,n)
  except OSError:pass
 raise RuntimeError('Install DejaVu Sans or Segoe UI')
for name,title,steps in [
 ('movie-category-recovery','Movie discovery: category recovery per indexer',[
 ('Stremio -> beam','Movie IMDb ID -> authenticate -> configuration'),
 ('Metadata and Indexer Cache','Resolve title/year; reuse a usable discovery cache entry'),
 ('beam -> Prowlarr','Search title + year with Movies category 2000 and selected indexer ID'),
 ('Inspect all normal title variants','Candidates? Use them. Error? Preserve failure. Empty arrays? Continue below.'),
 ('One recovery request -> Prowlarr','Same query and indexer ID; omit categories; same group deadline'),
 ('Validate -> provider cache -> files','Check title/year, cached availability, file identity and user preferences'),
 ('beam -> Stremio','Return eligible streams; save query strategy and counts in Search History')]),
 ('anime-identity-flow','Anime discovery: verify identity before using numbers',[
 ('Stremio -> beam','tt0388629:19:8 -> authenticate -> configuration'),
 ('Cinemeta -> Metadata Cache','Episode TVDB ID 6039176; air date 2017-05-07'),
 ('Anime Mapping Cache -> AniZip on miss','Lookup IMDb ID; source returns TVDB ID and absolute number 787'),
 ('Corroborate episode identity','Same IMDb ID + unique TVDB episode ID + same air date'),
 ('beam -> Prowlarr','Normal episode/season searches + one verified query: One Piece 787'),
 ('Provider cached-only checks -> file inventory','Parse actual episode position; reject checksum-only matches and combined files'),
 ('Verified files -> per-episode caches','Only uniquely mapped siblings in a bounded single-season pack are eligible'),
 ('beam -> Stremio','Return the requested episode; preserve mapping provenance and diagnostics')])]:
 im=Image.new('RGB',(1500,160+len(steps)*140),'#f5f8fc');d=ImageDraw.Draw(im)
 d.text((750,30),title,font=f(34),anchor='mt',fill='#17384c')
 for i,(heading,body) in enumerate(steps):
  y=105+i*140
  d.rounded_rectangle((45,y,1455,y+105),radius=12,fill='#e4effb',outline='#4b7596',width=2)
  d.text((750,y+12),heading,font=f(27),anchor='mt',fill='#17384c')
  d.text((750,y+55),body,font=f(22),anchor='mt',fill='#17384c')
  if i<len(steps)-1:
   d.line((750,y+105,750,y+132),fill='#4b7596',width=3)
   d.polygon([(744,y+125),(756,y+125),(750,y+135)],fill='#4b7596')
 im.save(out/(name+'.png'))
im=Image.new('RGB',(1800,1180),'#f5f8fc');d=ImageDraw.Draw(im)
d.text((900,24),'Anime request sequence: a cold request',font=f(34),anchor='mt',fill='#17384c')
xs=[130,480,850,1220,1630]
for x,label in zip(xs,['Stremio','beam','Metadata sources','Prowlarr','Stream provider']):
 d.rounded_rectangle((x-125,90,x+125,150),radius=10,fill='#e4effb',outline='#4b7596',width=2)
 d.text((x,108),label,font=f(24),anchor='mt',fill='#17384c')
 d.line((x,150,x,1130),fill='#b3c6d6',width=2)
def message(left,right,y,text):
 a,b=xs[left],xs[right]
 d.line((a,y,b,y),fill='#416d91',width=3)
 sign=1 if b>a else -1
 d.polygon([(b,y),(b-sign*12,y-6),(b-sign*12,y+6)],fill='#416d91')
 d.text(((a+b)/2,y-30),text,font=f(20),anchor='mt',fill='#17384c')
message(0,1,205,'IMDb ID + season + episode')
d.rectangle((255,235,705,310),fill='#fff0d9',outline='#b39459')
d.text((480,247),'Authenticate; content caches miss',font=f(20),anchor='mt',fill='#17384c')
d.text((480,277),'Metadata / mapping cache miss',font=f(20),anchor='mt',fill='#17384c')
message(1,2,365,'Resolve Cinemeta episode')
message(2,1,425,'TVDB ID + release date')
message(1,2,485,'AniZip lookup by IMDb ID')
message(2,1,545,'TVDB ID + date + absolute number')
d.rectangle((260,570,700,640),fill='#dff3e8',outline='#5c967d')
d.text((480,581),'Verify unique IDs and matching date',font=f(20),anchor='mt',fill='#17384c')
d.text((480,611),'Cache source facts and provenance',font=f(20),anchor='mt',fill='#17384c')
message(1,3,695,'Normal searches + verified absolute-number query')
message(3,1,755,'Candidate titles and hashes')
message(1,4,815,'Eligible hashes: cached-only check; resolve files')
message(4,1,875,'Cached inventory and provider-specific links')
d.rectangle((210,905,750,990),fill='#dff3e8',outline='#5c967d')
d.text((480,917),'Match files; filter, deduplicate and rank',font=f(20),anchor='mt',fill='#17384c')
d.text((480,947),'Cache verified requested/sibling files',font=f(20),anchor='mt',fill='#17384c')
message(1,0,1055,'Requested episode streams')
d.text((900,1135),'Cache hits skip the corresponding calls. Missing mapping skips absolute search, not normal discovery.',font=f(22),anchor='mt',fill='#17384c')
im.save(out/'anime-request-sequence.png')

im=Image.new('RGB',(1800,1050),'#f5f8fc');d=ImageDraw.Draw(im)
d.text((900,24),'Independent indexers: retain completed results',font=f(34),anchor='mt',fill='#17384c')
xs=[130,480,850,1220,1630]
for x,label in zip(xs,['Stremio','beam','Prowlarr: Knaben','Prowlarr: EZTV','Stream provider']):
 d.rounded_rectangle((x-125,90,x+125,150),radius=10,fill='#e4effb',outline='#4b7596',width=2)
 d.text((x,108),label,font=f(23),anchor='mt',fill='#17384c')
 d.line((x,150,x,980),fill='#b3c6d6',width=2)
message(0,1,210,'Movie or episode request')
d.text((900,250),'Metadata resolved; enabled indexer list known; Indexer Cache misses',font=f(22),anchor='mt',fill='#17384c')
message(1,2,330,'Search with indexerIds=2')
message(1,3,405,'Search with indexerIds=5')
message(2,1,485,'Candidates after 1 second (illustrative)')
d.rectangle((230,520,730,600),fill='#dff3e8',outline='#5c967d')
d.text((480,532),'Retain candidates; cache completed search',font=f(20),anchor='mt',fill='#17384c')
d.text((480,564),'EZTV still waiting on FlareSolverr',font=f(20),anchor='mt',fill='#17384c')
message(1,3,670,'8-second group deadline: cancel HTTP wait')
message(1,4,750,'Validate retained hashes; cached-only resolution')
message(4,1,825,'Eligible files and links, if available')
message(1,0,910,'Streams; record incomplete discovery')
d.text((900,995),'Both indexer lanes are the same Prowlarr instance. IDs/timing are illustrative. Slow work may continue upstream.',font=f(20),anchor='mt',fill='#17384c')
im.save(out/'independent-indexer-sequence.png')
