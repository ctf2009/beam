"""Provider sequences for BookStack: implemented Premiumize, implemented TorBox."""
from pathlib import Path
import sys
from PIL import Image, ImageDraw, ImageFont
OUT=Path(__file__).resolve().parents[1]/'docs/diagrams'
F=ImageFont.truetype('C:/Windows/Fonts/segoeui.ttf',25)
B=ImageFont.truetype('C:/Windows/Fonts/segoeuib.ttf',30)
T=ImageFont.truetype('C:/Windows/Fonts/segoeuib.ttf',38)
def render(provider,proposed,steps,name):
    if len(sys.argv) > 1 and name != sys.argv[1]:
        return
    height=340+len(steps)*120
    im=Image.new('RGB',(1600,height),'#f5f8fc');d=ImageDraw.Draw(im)
    d.text((45,25),f'beam | {provider} provider sequence',font=T,fill='#18334b')
    d.text((45,85),('IMPLEMENTED - TorBox live account acceptance pending.' if proposed else 'IMPLEMENTED — current Premiumize provider flow.'),font=F,fill='#73521b')
    d.text((45,125),'Starting point: authenticated request; private/shared caches miss; discovery supplies eligible hashes.',font=F,fill='#18334b')
    for x,label in [(330,'beam provider'),(1260,provider+' API')]:
        d.text((x-110,185),label,font=B,fill='#18334b')
        d.line((x,235,x,height-85),fill='#b5c7d6',width=2)
    for i,(kind,title,detail) in enumerate(steps):
        y=260+i*120
        if kind=='note':
            d.rounded_rectangle((90,y,1510,y+90),radius=10,fill='#e7f6f0',outline='#8eb6a4',width=2)
            d.text((110,y+7),title,font=B,fill='#18334b');d.text((110,y+49),detail,font=F,fill='#18334b')
        else:
            a,b=(330,1260) if kind=='send' else (1260,330)
            d.text((350,y),title,font=F,fill='#18334b')
            d.text((350,y+35),detail,font=F,fill='#486079')
            yy=y+85;d.line((a,yy,b,yy),fill='#42698b',width=3)
            sign=1 if b>a else -1
            d.polygon([(b,yy),(b-14*sign,yy-7),(b-14*sign,yy+7)],fill='#42698b')
    d.text((45,height-55),'Only the requested movie/episode is returned to Stremio. Video bytes come directly from the provider.',font=F,fill='#18334b')
    im.save(OUT/name)

render('TorBox',True,[
('send','1. POST /torrents/checkcached — batch hashes A and B','Bearer key; format=list, list_files=false; no account mutation.'),
('reply','2. Availability: A cached; B not cached (illustrative)','Skip B. A is only a candidate for cached-only attachment.'),
('note','3. Check TorBox Account Torrent Cache for A','Mapping hit: verify inventory. Miss: bounded account lookup, then attach only if absent.'),
('send','4. POST /torrents/createtorrent — magnet for A','add_only_if_cached=true; allow_zip=false; never enable queued mode.'),
('reply','5. Success: account torrent ID, for example 12345','If no longer cached: reject/skip A. Never retry without the cached-only flag.'),
('send','6. GET /torrents/mylist?id=12345&bypass_cache=true','Read this account item; check hash, readiness, paths, sizes and file IDs.'),
('reply','7. File inventory for A','Files/IDs are account state. Missing or not-ready files do not become playable results.'),
('note','8. Validate files → group by episode → apply preferences and caps','Retain account file IDs privately. For packs, select bounded eligible sibling-episode options too.'),
('send','9. POST /torrents/requestdl/batch','Current key is sent server-side as token; one torrent ID plus selected file IDs.'),
('reply','10. Private CDN links for successfully resolved files','Validate HTTPS links; handle partial failures. CDN URLs can contain the account key.'),
('note','11. Store eligible cache results and return requested streams','Complete results: Torrent Cache + encrypted User Torrent Cache; account mapping remains private.')
], 'torbox-provider-sequence.png')

render('Premiumize',False,[
('send','1. POST /api/cache/check — batch eligible hashes','Bearer key; at most 100 eligible distinct hashes.'),
('reply','2. Availability corresponding to each requested hash','Only confirmed cached hashes continue; at most 20 go to file resolution.'),
('send','3. POST /api/transfer/directdl — one cached hash per call','Current credential; up to four file workers and a shared 30-second file budget.'),
('reply','4. content[]: file paths, sizes and private links','One torrent may contain a movie, an episode, a pack or unrelated files.'),
('note','5. Validate and group files by movie or complete episode ID','Apply preferences, deduplicate, cap per resolution and format stream labels.'),
('note','6. Optional Fast results: count eligible requested-video streams','Target met: cancel and join owned work. Siblings do not count toward the target.'),
('note','7. Complete results or explicit Fast target: normal private TTL','Shared Torrent Cache requires complete evidence; it never stores private URLs.'),
('note','8. Positive incomplete results: encrypted private cache for at most 60 seconds','No shared assembled write; retry after expiry. Empty results and failures are never cached.'),
('note','9. Return requested streams and record search history','Availability latency remains upstream. The normal path may prepare validated pack siblings.')
], 'premiumize-provider-sequence.png')
