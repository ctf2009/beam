"""Render the three proposed request walkthroughs for BookStack; no Mermaid dependency."""
from pathlib import Path
import textwrap
from PIL import Image, ImageDraw, ImageFont

OUT = Path(__file__).resolve().parents[1] / 'docs' / 'diagrams'
FONT = 'C:/Windows/Fonts/segoeui.ttf'
XS = [110, 360, 660, 960, 1260, 1590]
ACTORS = ['Stremio', 'Beam', 'Beam caches', 'Cinemeta', 'Prowlarr', 'Premiumize']

def render(kind):
    movie, pack = kind == 'movie', kind == 'season-pack'
    target = 'movie' if movie else 'S01E02'
    query = 'The Matrix 1999' if movie else ('Game of Thrones S01' if pack else 'Game of Thrones S01E02')
    rows = [(0,1,'Request ' + target), (1,1,'Authenticate; load configuration, provider and preferences')]
    if not movie:
        rows += [(1,2,'Episode Lookup Cache: tt0944947:1:2'), (2,1,'MISS')]
    rows += [(1,2,'IMDb Metadata Cache lookup'), (2,1,'MISS'),
             (1,3,'Get movie metadata' if movie else 'Get series metadata and episode list'),
             (3,1,'Metadata response'), (1,2,'Save metadata; retain requested details'),
             (1,2,'Indexer Cache: exact query'), (2,1,'MISS'),
             (1,4,'Search: ' + query), (4,1,'Four candidates: A, B, C, D + hashes'),
             (1,2,'Save all four candidates'), (1,1,'Validate candidate identity and release labels'),
             (1,5,'One cache/check: A, B, C, D + current user credential'), (5,1,'[true, false, true, true]: skip uncached B'),
             (1,2,'Torrent Cache: hashes A, C, D'), (2,1,'MISS'),
             (1,5,'Three directdl calls: A, C, D; each uses current user credential'),
             (5,1,'Three responses: pack files + fresh links' if pack else 'Three responses: video file + fresh link each'),
             (1,2,'Save file paths and sizes only; no links'),
             (1,1,'Validate and select ' + target + ' by exact file path')]
    if not movie:
        rows += [(1,2,'Save verified episode reference' + ('s for unambiguous pack files' if pack else ''))]
    rows += [(1,1,'2 GB limit rejects C; keep A (1080p) and D (720p)'), (1,0,'Two streams: A and D')]
    if movie:
        rows = [
            (0,1,'Request movie: tt0133093'),
            (1,1,'Authenticate; validate configuration ownership; load preferences'),
            (1,2,'User Torrent Cache: user + configuration + movie ID'), (2,1,'MISS'),
            (1,2,'Torrent Cache: movie + tt0133093'), (2,1,'MISS'),
            (1,2,'IMDb Metadata Cache: movie + tt0133093'), (2,1,'MISS'),
            (1,3,'Get movie metadata'), (3,1,'The Matrix, 1999'),
            (1,2,'Save metadata; pass title and year onward'),
            (1,2,'Indexer Cache: exact movie search'), (2,1,'MISS'),
            (1,4,'Search: The Matrix 1999'), (4,1,'Four candidates: A, B, C, D'),
            (1,2,'Save normalised candidates'),
            (1,1,'Validate release title/year; deduplicate eligible hashes'),
            (1,5,'One cache/check: A, B, C, D; current user credential'),
            (5,1,'[true, false, true, true]: skip B'),
            (1,5,'Three directdl calls: A, C, D; current user credential'),
            (5,1,'File information and generated URLs'),
            (1,1,'Validate movie files and extract release information'),
            (1,2,'Torrent Cache: save movie with A, C, D; no links'),
            (1,1,'Apply preferences and caps: keep A and D; reject oversized C'),
            (1,2,'User Torrent Cache: save A/D streams with private URLs'),
            (1,0,'Two streams: A and D')]
    if kind == 'single-episode':
        rows = [
            (0,1,'Request series: tt0944947:1:2'),
            (1,1,'Authenticate; load configuration and requested S01E02'),
            (1,2,'User Torrent Cache: user + config + episode'), (2,1,'MISS'),
            (1,2,'Torrent Cache: series + full episode ID'), (2,1,'MISS'),
            (1,2,'IMDb Metadata Cache: series parent and episode'), (2,1,'Both MISS'),
            (1,3,'One series metadata request'), (3,1,'Series parent and episode list'),
            (1,2,'Save parent and episodes; retain S01E02 for this request'),
            (1,2,'Indexer Cache: exact episode query'), (2,1,'MISS'),
            (1,4,'Search: Game of Thrones S01E02'), (4,1,'Four candidates: A, B, C, D'),
            (1,2,'Save normalised candidate list'),
            (1,1,'Validate candidate identity; ask provider to resolve cached files'),
            (1,5,'Premiumize internal example: one cache/check for A-D'),
            (5,1,'A, C, D cached; B unavailable'),
            (1,5,'Premiumize internal example: three directdl calls'),
            (5,1,'File details and current user links'),
            (1,1,'Require one main video; exact series + S01E02; reject packs'),
            (1,2,'Torrent Cache: verified A/C/D facts; no private links'),
            (1,1,'Apply file size, quality preferences and result caps'),
            (1,2,'User Torrent Cache: encrypted A/D streams for this episode'),
            (1,0,'Return two streams for S01E02')]
    if pack:
        rows = [
            (0,1,'Request S01E02: tt0944947:1:2'),
            (1,1,'Authenticate; load user configuration'),
            (1,2,'User Torrent Cache; then Torrent Cache'), (2,1,'Both MISS'),
            (1,2,'IMDb Metadata Cache: parent and episode'), (2,1,'MISS'),
            (1,3,'Get series metadata'), (3,1,'Series and episode list'),
            (1,2,'Save metadata; retain episode identities'),
            (1,2,'Indexer Cache: episode and season queries'), (2,1,'MISS'),
            (1,4,'Episode + season searches (example)'), (4,1,'A/B packs, C single episode, D uncached'),
            (1,2,'Save candidates per query'),
            (1,1,'Validate series; admit eligible packs; deduplicate hashes'),
            (1,5,'One cache/check: hashes A, B, C, D'), (5,1,'A/B/C cached; skip D'),
            (1,5,'Three directdl calls: one each for A, B, C'),
            (5,1,'File lists and current-user links'),
            (1,1,'Parse every file; validate series and episode identity'),
            (1,1,'Accumulate episode map across all processed hashes'),
            (1,1,'E01: A/B; E02: A/B/C; E03: A/B'),
            (1,2,'For each episode: Torrent Cache facts (no links)'),
            (1,1,'Per episode: filters, deduplication, ordering and cap'),
            (1,2,'For each episode: User Torrent Cache private streams'),
            (1,0,'Return S01E02 only: A and C (B exceeds 2 GB)')]
    height = 210 + len(rows)*105 + 130
    im = Image.new('RGB', (1780,height), '#ffffff')
    d = ImageDraw.Draw(im)
    font = ImageFont.truetype(FONT,24)
    small = ImageFont.truetype(FONT,21)
    title = {'movie':'1. A movie','single-episode':'2. A single episode','season-pack':'3. An episode from a season pack'}[kind]
    d.text((35,20),title,font=ImageFont.truetype(FONT,36),fill='#18354c')
    subtitle = 'Illustrative four-candidate flow | Empty caches | One result per resolution'
    if pack: subtitle += ' | Season search explicitly chosen for this example'
    d.text((35,76),subtitle,font=small,fill='#465b69')
    for x, name in zip(XS,ACTORS):
        d.rounded_rectangle((x-99,120,x+99,175),radius=9,fill='#e6eff7',outline='#47677f',width=2)
        d.text((x,147),name,font=font,anchor='mm',fill='#18354c')
        for y in range(177,height-110,15): d.line((x,y,x,y+7),fill='#b8c9d5',width=2)
    for i,(a,b,label) in enumerate(rows):
        y=220+i*105
        x1,x2=XS[a],XS[b]
        if a == b:
            box=(x1-55,y-32,x1+710,y+29)
            d.rounded_rectangle(box,radius=7,fill='#fff4d9',outline='#b79747')
            d.text((x1-40,y-2),label,font=small,anchor='lm',fill='#54431f')
            continue
        col = '#227356' if a>b else '#2b5678'
        if a>b:
            for x in range(min(x1,x2),max(x1,x2),17): d.line((x,y,min(x+10,max(x1,x2)),y),fill=col,width=3)
        else: d.line((x1,y,x2,y),fill=col,width=3)
        direction=1 if x2>x1 else -1
        d.polygon([(x2,y),(x2-direction*12,y-7),(x2-direction*12,y+7)],fill=col)
        width=max(abs(x2-x1),370)
        lines=textwrap.wrap(label,width=int(width/11.5))
        txt='\n'.join(lines)
        tx=(x1+x2)/2
        bb=d.multiline_textbbox((tx,y-18-len(lines)*12),txt,font=small,anchor='mm',align='center',spacing=3)
        d.rectangle((bb[0]-5,bb[1]-3,bb[2]+5,bb[3]+2),fill='white')
        d.multiline_text((tx,y-18-len(lines)*12),txt,font=small,anchor='mm',align='center',spacing=3,fill=col)
    note = 'Shared Torrent Cache: no links. User Torrent Cache: encrypted links; provider TTL (local test: 365 days).' if movie else ('Implemented single episodes: shared facts have no links; private links are encrypted. Provider encapsulation is deferred.' if kind == 'single-episode' else 'Shared Torrent Cache: no links. User Torrent Cache: encrypted links for the requesting configuration.')
    d.text((35,height-85),note,font=small,fill='#465b69')
    footer = 'Movie playback is implemented. Cache shortcuts, spelling variants and validation fallback are explained below.' if movie else ('Single-episode playback is implemented. No season-pack search, selection or cross-episode indexing.' if kind == 'single-episode' else 'Cache-hit shortcuts and failure paths are explained below the diagram. Season-pack playback remains proposed.')
    d.text((35,height-50),footer,font=small,fill='#465b69')
    im.save(OUT / ('sequence-'+kind+'.png'))

if __name__ == '__main__':
    OUT.mkdir(parents=True,exist_ok=True)
    for kind in ['movie','single-episode','season-pack']: render(kind)




