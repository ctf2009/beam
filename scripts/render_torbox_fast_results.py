from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
out=Path(__file__).resolve().parents[1] / 'docs/diagrams'
def font(n):
 for name in ('DejaVuSans.ttf','segoeui.ttf'):
  try: return ImageFont.truetype(name,n)
  except OSError: pass
 raise RuntimeError('Install DejaVu Sans or Segoe UI to render the diagrams')
def canvas(h,title,subtitle):
 im=Image.new('RGB',(1600,h),'#f6f8fc'); d=ImageDraw.Draw(im)
 d.text((800,24),title,font=font(33),anchor='mt',fill='#18344e')
 d.text((800,75),subtitle,font=font(22),anchor='mt',fill='#586c82')
 return im,d
def box(d,x,y,w,h,lines,color='#e5efff'):
 d.rounded_rectangle((x,y,x+w,y+h),radius=14,fill=color,outline='#55759a',width=2)
 for i,s in enumerate(lines): d.text((x+w/2,y+14+31*i),s,font=font(23),anchor='mt',fill='#18344e')
def arrow(d,x,y,xx,yy):
 d.line((x,y,xx,yy),fill='#426c93',width=3)
 if y==yy:
  sign=1 if xx>x else -1
  d.polygon([(xx,yy),(xx-sign*12,yy-6),(xx-sign*12,yy+6)],fill='#426c93')
 else: d.polygon([(xx,yy),(xx-6,yy-12),(xx+6,yy-12)],fill='#426c93')
im,d=canvas(1290,'Fast results: collect enough, then return','PROPOSAL | TorBox only | Example target: 3 playable streams for the requested episode')
box(d,200,130,1200,90,['Authenticate, load configuration, read User Torrent Cache','Cached eligible results already meet target? Return them.'])
arrow(d,800,220,800,265)
box(d,200,265,1200,90,['Otherwise reuse usable links and resolve remaining work','Normal metadata/discovery, cached-only provider checks and HTTP limits'])
arrow(d,800,355,800,400)
box(d,200,400,1200,120,['Incremental inventory -> matching -> selected file links','Count after identity checks, filters, deduplication and per-resolution caps','Only the requested movie / episode contributes to the target'])
arrow(d,800,520,800,565)
box(d,200,565,1200,70,['Enough eligible, resolved streams?'])
d.line((800,635,800,665,410,665,410,700),fill='#426c93',width=3)
d.line((800,665,1190,665,1190,700),fill='#426c93',width=3)
box(d,60,700,700,115,['YES: freeze ranked response snapshot','Stop new work; cancel and join owned workers','Check configuration and deadline again'],'#dff4e8')
box(d,840,700,700,115,['NO: continue within normal limits','Exhausted? Return fewer eligible streams.','Deadline? Preserve existing timeout policy.'],'#fff0d9')
arrow(d,410,815,410,860)
box(d,60,860,700,115,['Save encrypted partial entry if work remains','Reason: TARGET_REACHED, not provider failure','Do not promote an incomplete shared cache'],'#dff4e8')
arrow(d,410,975,410,1020)
box(d,60,1020,700,80,['Return one normal Stremio JSON response','No later additions to that response'])
box(d,840,860,700,240,['Next request:','Target still satisfied -> cached return','Below target -> recover unfinished work','Keep real-error backoff / Retry-After','Never renew an old link by retrying','Other pack episodes do not count'])
box(d,200,1150,1200,85,['Trade-off: faster response may miss a slower, better release','This does not shorten a Prowlarr search before candidates become available.'],'#fce7e7')
im.save(out/'torbox-fast-flow.png')
im,d=canvas(1540,'Fast results: first request and repeat request','PROPOSED SEQUENCE | A, C and D succeed; B rejected; E interrupted; F not started')
xs=[120,450,800,1150,1480]; names=['Stremio','Beam','User Torrent Cache','TorBox workers','TorBox API']
for x,name in zip(xs,names):
 box(d,x-108,125,216,58,[name])
 for yy in range(190,1450,18): d.line((x,yy,x,yy+9),fill='#a1b2c4',width=2)
def msg(a,b,y,label):
 arrow(d,xs[a],y,xs[b],y)
 d.text(((xs[a]+xs[b])/2,y-29),label,font=font(20),anchor='mt',fill='#18344e')
def note(y,text,color='#fff0d9'):
 d.rounded_rectangle((200,y,1400,y+57),radius=8,fill=color,outline='#9cabbc')
 d.text((800,y+13),text,font=font(21),anchor='mt',fill='#18344e')
msg(0,1,235,'GET stream / series / tt0944947:1:2')
msg(1,2,300,'Read owner + config + episode key')
msg(2,1,355,'MISS')
note(390,'Beam resolves metadata/discovery and confirms cached hashes using the normal flow.')
msg(1,3,500,'Begin bounded candidate processing')
msg(3,4,560,'Inventory + selected link calls')
msg(4,3,620,'Candidate results arrive independently')
msg(3,1,680,'A ready: eligible count 1')
msg(3,1,740,'B rejected: count stays 1')
msg(3,1,800,'C ready: eligible count 2')
msg(3,1,860,'D ready: eligible count 3')
note(890,'TARGET REACHED: freeze A/C/D; do not wait for all candidates to finish.','#dff4e8')
msg(1,3,1000,'Stop scheduling; cancel E; F stays unstarted')
msg(3,1,1060,'Owned workers joined; permits released')
msg(1,2,1120,'Save encrypted PARTIAL / TARGET_REACHED')
msg(1,0,1180,'200 JSON: 3 streams')
note(1210,'Later request: links are unexpired and still satisfy target 3.','#dff4e8')
msg(0,1,1320,'Same episode request')
msg(1,2,1380,'Read entry; validate revision and link expiry')
msg(2,1,1430,'PARTIAL hit, target satisfied')
msg(1,0,1490,'200 JSON: 3 streams; no TorBox calls')
im.save(out/'torbox-fast-sequence.png')
