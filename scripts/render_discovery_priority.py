from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
root=Path(__file__).resolve().parents[1]
im=Image.new('RGB',(1500,1420),'#f5f8fc');d=ImageDraw.Draw(im)
font_path=next(path for path in ('C:/Windows/Fonts/segoeui.ttf','/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf') if Path(path).exists())
bold_path=next(path for path in ('C:/Windows/Fonts/segoeuib.ttf','/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf') if Path(path).exists())
font=ImageFont.truetype(font_path,25)
bold=ImageFont.truetype(bold_path,30)
d.text((60,30),'beam | bounded discovery and Fast results',font=bold,fill='#18334b')
rows=[
 ('1. Prowlarr search returns; release its search slot','Other indexers can search while these candidates wait for missing hashes.'),
 ('2. Consult Indexer Cache for the hash','A hit reuses the hash. A miss proceeds to a bounded HTTP lookup.'),
 ('3. Two concurrent identity lookups','At most two active HTTP calls globally; up to twenty links admitted per search.'),
 ('4. Publish each completed hash','The owner updates the original candidate position; a slow first result does not block progress.'),
 ('5. Premiumize checks cached availability','One batched check. Only cached hashes proceed to file resolution.'),
 ('6. Fast mode orders promising releases first','Preference-compatible hints first; quality rounds preserve lower-resolution opportunities.'),
 ('7. Resolve files with four global workers','Validate actual identity and files; apply preferences, deduplication and resolution caps.'),
 ('8. Target met, work finished or deadline reached','Cancel and join unfinished owned work. Pack siblings do not satisfy the requested-video target.'),
 ('9. Return and cache eligible results','Partial/fast assemblies remain private. Full mode retains its existing discovery ordering.')]
for i,(title,detail) in enumerate(rows):
 y=105+i*137
 d.rounded_rectangle((60,y,1440,y+105),radius=12,fill='#e5f2ef' if i<4 else '#e6eef9',outline='#7896aa',width=2)
 d.text((85,y+13),title,font=bold,fill='#18334b');d.text((85,y+59),detail,font=font,fill='#18334b')
 if i<len(rows)-1:
  yy=y+105;d.line((750,yy,750,yy+30),fill='#42698b',width=3)
  d.polygon([(750,yy+30),(743,yy+20),(757,yy+20)],fill='#42698b')
d.text((60,1360),'Ranking hints never replace validation. Existing timeouts, origin checks and cache ownership remain enforced.',font=font,fill='#18334b')
im.save(root/'docs/diagrams/discovery-priority.png')
