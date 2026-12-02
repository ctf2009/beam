"""Historical 2026-11-30 draft, superseded by BookStack page 466.

These old diagrams describe credential-scoped link caching, which was rejected.
Do not use them as the current design: caches now hold shared generic data only;
provider credentials and playback links belong to the current request.
Retained only as editable historical diagram source.
"""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
import math

OUT = Path(__file__).resolve().parents[1] / 'docs' / 'diagrams'
FONT = 'C:/Windows/Fonts/segoeui.ttf'
class Chart:
    def __init__(self, title, subtitle, height):
        self.im = Image.new('RGB', (1500, height), '#f6f8fc')
        self.d = ImageDraw.Draw(self.im)
        self.d.text((45, 25), title, font=ImageFont.truetype(FONT, 35), fill='#122b45')
        self.d.text((45, 80), subtitle, font=ImageFont.truetype(FONT, 21), fill='#41556d')
    def box(self, xy, text, kind='normal'):
        colours = {'normal':('#e4edf8','#173c63'), 'decision':('#fff2ce','#684c0a'),
                   'good':('#d9f1e6','#14543c'), 'bad':('#fbe4e2','#822d29')}
        bg, fg = colours[kind]
        self.d.rounded_rectangle(xy, 15, fill=bg, outline=fg, width=2)
        x1,y1,x2,y2=xy
        self.d.multiline_text(((x1+x2)/2,(y1+y2)/2),text,font=ImageFont.truetype(FONT,23),fill=fg,anchor='mm',align='center',spacing=7)
    def arrow(self, points, label=None, labelxy=None):
        self.d.line(points, fill='#536b85', width=3)
        x,y=points[-1];a,b=points[-2];ang=math.atan2(y-b,x-a)
        self.d.polygon([(x,y),(x-14*math.cos(ang-.5),y-14*math.sin(ang-.5)),(x-14*math.cos(ang+.5),y-14*math.sin(ang+.5))],fill='#536b85')
        if label:
            px,py=labelxy
            font=ImageFont.truetype(FONT,20)
            bounds=self.d.textbbox((px,py),label,font=font)
            self.d.rectangle((bounds[0]-5,bounds[1]-3,bounds[2]+5,bounds[3]+3),fill='#f6f8fc')
            self.d.text((px,py),label,font=font,fill='#273e57')
    def note(self, y, text):
        self.d.multiline_text((45,y),text,font=ImageFont.truetype(FONT,21),fill='#41556d',spacing=8)
    def save(self, name): self.im.save(OUT / name)

c=Chart('1. Find candidates: verified lookup before Cinemeta', 'Proposed flow | series / tt0944947:1:2 | authenticate before any cache reuse', 1540)
c.box((340,140,870,230),'Authenticate + load current configuration\nValidate media type and full episode ID')
c.box((1020,140,1450,230),'Invalid key / ownership / ID\nReject request','bad')
c.arrow([(870,185),(1020,185)],'INVALID',(885,150))
c.arrow([(605,230),(605,290)])
c.box((340,290,870,390),'Verified episode-to-file lookup\nCurrent scope and matching provenance?','decision')
c.box((1020,290,1450,410),'Known torrent hashes + file references\nGo to provider gates (diagram 2)\nCinemeta not required','good')
c.arrow([(870,340),(1020,340)],'HIT',(910,305))
c.arrow([(605,390),(605,490)],'MISS / unusable',(620,420))
c.box((340,490,870,590),'Metadata cache\nUsable target and search metadata?','decision')
c.box((1020,490,1450,590),'Call Cinemeta\nStore parent + episode metadata')
c.arrow([(870,540),(1020,540)],'MISS',(900,505))
c.arrow([(1020,565),(955,565),(955,650),(605,650)])
c.arrow([(605,590),(605,700)],'HIT',(620,610))
c.box((340,700,870,800),'Discovery cache\nFresh result for this exact query?','decision')
c.box((1020,700,1450,800),'Call Prowlarr\nStore normalised query result')
c.arrow([(870,750),(1020,750)],'MISS',(900,715))
c.arrow([(1020,780),(955,780),(955,860),(605,860)])
c.arrow([(605,800),(605,920)],'HIT',(620,820))
c.box((340,920,870,1020),'Validate release / series association\nParse labels; exclude sources; deduplicate')
c.arrow([(605,1020),(605,1100)])
c.box((340,1100,870,1210),'Candidate hashes\nGo to provider gates (diagram 2)','good')
c.box((1020,920,1450,1030),'No usable metadata or candidates?\nFinish with no playable result\nKeep failure/partial diagnostics','bad')
c.note(1270,'HIT means usable and fresh, not merely a row existing in storage.\nIf known candidates produce no eligible files, allow at most one bounded discovery pass.\nIf they do produce results, refreshing discovery for more choices is still an open policy decision.\nMetadata failures stop discovery; they do not invalidate an independently verified known-file path.\nAll cache namespaces and fast-path orchestration shown here remain proposed.')
c.save('cache-flow-1-candidates.png')

c=Chart('2. Resolve each candidate: availability and links are separate', 'Proposed flow | key scope = provider + credential revision + torrent hash', 1760)
c.box((340,140,870,230),'Candidate hash from verified lookup\nor validated Prowlarr discovery')
c.arrow([(605,230),(605,290)])
c.box((340,290,870,400),'Beam availability cache\nFresh cached / not-cached answer?','decision')
c.box((1020,290,1450,400),'Premiumize cache/check\nBatch only missing / expired hashes\nStore confirmed true or false')
c.arrow([(870,345),(1020,345)],'MISS',(900,310))
c.arrow([(1020,375),(955,375),(955,480),(870,480)],'true',(910,430))
c.arrow([(605,400),(605,450)],'true HIT',(620,410))
c.box((340,450,870,550),'Eligible cached candidate\nFresh resolution with reusable links?','decision')
c.box((35,450,275,575),'false / unknown\nSkip candidate\nNo old-link fallback','bad')
c.arrow([(340,345),(150,345),(150,450)],'false HIT',(150,310))
c.box((1020,450,1450,565),'Premiumize directdl*\nStore entire file listing + encrypted links\nPublish a new resolution generation')
c.arrow([(870,510),(1020,510)],'MISS',(900,475))
c.arrow([(1020,540),(955,540),(955,640),(870,640)])
c.arrow([(605,550),(605,610)],'HIT',(620,565))
c.box((340,610,870,730),'Validate exact requested episode\nReject samples / conflicts / ambiguity\nRecheck references against this generation')
c.box((1020,640,1450,760),'Cache complete pack once\nDerive verified episode references\nNever duplicate links in the index','good')
c.arrow([(870,685),(1020,685)])
c.arrow([(605,730),(605,820)])
c.box((340,820,870,930),'Apply current configuration preferences\nSelected-file size, source / quality\nDo not filter using pack total size')
c.box((1020,820,1450,930),'Cache/check false or error\nor directdl failure\nSkip this candidate','bad')
c.arrow([(1450,345),(1480,345),(1480,870),(1450,870)])
c.arrow([(1450,510),(1480,510)])
c.arrow([(605,930),(605,1020)])
c.box((340,1020,870,1130),'Collect eligible files across candidates\nDeduplicate, rank, apply resolution caps')
c.arrow([(605,1130),(605,1230)])
c.box((340,1230,870,1340),'Return friendly Stremio streams\nUse matching file links','good')
c.box((1020,1020,1450,1140),'No eligible files from known lookup?\nOne bounded discovery pass\nOtherwise finish empty','bad')
c.arrow([(870,1080),(1020,1080)],'NONE',(900,1045))
c.note(1410,'* Cached-only race semantics must be verified before implementing directdl playback.\nCache/check errors or malformed answers are unknown, never cached=true or confirmed absence.\nA fresh false answer blocks use of an otherwise fresh old link. Directdl errors skip the candidate.\nA listing miss can be repaired from its known hash without Cinemeta if identity provenance is valid.\nLink TTL is a local reuse policy, not a guarantee of provider validity; actual lifetime remains unverified.\nNo transfer/create fallback; no video bytes are downloaded into these caches.')
c.save('cache-flow-2-provider.png')
