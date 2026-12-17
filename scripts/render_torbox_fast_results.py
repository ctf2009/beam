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
im,d=canvas(1290,'Fast results: collect enough, then return','v0.1.2 | TorBox only | Example target: 3 playable streams for the requested episode')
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
im,d=canvas(1540,'Fast results: first request and repeat request','v0.1.2 SEQUENCE | A, C and D succeed; B rejected; E interrupted; F not started')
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


im,d=canvas(1030,'Normal mode: requested episode before sibling links','Fast results OFF | Example: 100 sibling files in A; requested episode only in B')
box(d,200,130,1200,100,['Stremio asks for episode 1; both candidates are provider-cached','Shared capacity: 100 links (less any retained usable links)'])
arrow(d,800,230,800,280)
box(d,100,280,660,125,['Candidate A inventory finishes first','100 eligible sibling files; no episode 1','Keep matched inventory; request no links'])
box(d,840,280,660,125,['Candidate B inventory finishes later','Episode 1 matches and passes filters','Resolve its link now: 1 slot used'])
arrow(d,430,405,430,455)
arrow(d,1170,405,1170,455)
box(d,100,455,1400,85,['WAIT until all admitted requested-episode chains settle','Fatal failure? Apply failure policy; do not start sibling work.'],'#fff0d9')
arrow(d,800,540,800,590)
box(d,200,590,1200,120,['Now resolve optional siblings using remaining capacity','Reuse A inventory; no second inventory or attachment call','At most 99 sibling links; the last file stays pending as LIMIT'])
arrow(d,800,710,800,760)
box(d,200,760,1200,100,['Save separate encrypted User Torrent Cache entries per episode','Return episode 1 to Stremio; no sibling URL appears in its result'])
box(d,200,900,1200,80,['Fast results ON: requested links only; no sibling phase','Safety cap remains 100; optional pre-seeding cannot starve playback.'],'#dff4e8')
im.save(out/'torbox-requested-first.png')


im,d=canvas(1080,'TorBox partial recovery: private success, shared evidence','v0.1.2 | A succeeds; B fails; the next eligible request retries B')
box(d,200,130,1200,100,['Stremio requests one episode; all playback caches miss','Discover candidates; confirm cached hashes; validate inventories'])
arrow(d,800,230,800,275)
box(d,200,275,1200,100,['A resolves a playable link; B fails','Save A + original expiry + pending B in encrypted User Torrent Cache'])
arrow(d,800,375,800,420)
box(d,200,420,1200,100,['Repeat before retry time: return A if still valid','Retry due: keep A; recheck B availability, inventory and missing links'])
arrow(d,800,520,800,565)
box(d,200,565,1200,100,['B succeeds: private result can become COMPLETE','A keeps its original expiry; return the requested episode only'])
arrow(d,800,665,800,710)
box(d,200,710,1200,135,['Do not promote this recovered result to shared Torrent Cache','Earlier private files were filtered for the original user','Earlier unfiltered matching evidence is not persisted'],'#fff0d9')
box(d,200,900,1200,115,['Only a fresh complete pass can populate shared Torrent Cache','Another configuration can use discovery if that shared entry is absent','No API keys, account IDs or private links enter shared entries'],'#dff4e8')
im.save(out/'torbox-partial-cache.png')
