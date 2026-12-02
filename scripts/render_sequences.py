"""Local renderer for Beam's sequence sources; no external diagram service."""
from pathlib import Path
import re, textwrap
from PIL import Image, ImageDraw, ImageFont

root = Path(__file__).resolve().parents[1] / "docs" / "diagrams"
font_path = "C:/Windows/Fonts/segoeui.ttf"
font = ImageFont.truetype(font_path, 20)
small = ImageFont.truetype(font_path, 18)
titles = ["Admin creates a user", "First login and MFA enrolment", "Normal login", "Admin MFA recovery", "Create and verify a configuration", "Install in Stremio"]
for index, path in enumerate(sorted(root.glob("*.mmd"))):
    participants, events = [], []
    for line in path.read_text().splitlines():
        line = line.strip()
        m = re.match(r"(?:actor|participant) (\w+)(?: as (.+))?", line)
        if m:
            participants.append((m[1], m[2] or m[1]))
        elif line and line != "sequenceDiagram":
            events.append(line)
    width = max(1500, len(participants) * 290)
    height = 180 + len(events) * 100
    im = Image.new("RGB", (width, height), "#f7f9fc")
    draw = ImageDraw.Draw(im)
    title = titles[int(path.stem[1:])-1] if path.stem[1:].isdigit() and int(path.stem[1:]) <= len(titles) else path.stem.replace('_', ' ')
    draw.text((35, 20), title, font=ImageFont.truetype(font_path, 28), fill="#132a43")
    xs = {p[0]: int(130 + n * (width-260)/max(1,len(participants)-1)) for n,p in enumerate(participants)}
    for key, label in participants:
        x = xs[key]
        draw.rounded_rectangle((x-115,75,x+115,130),radius=8,fill="#173c63")
        draw.text((x,102),label,font=font,fill="white",anchor="mm")
        for y in range(140,height-25,16):
            draw.line((x,y,x,y+8),fill="#a4b3c4",width=2)
    for n,event in enumerate(events):
        y = 175 + n*100
        m = re.match(r"(\w+)(-->>|->>)(\w+):\s*(.*)",event)
        if m:
            a, arrow, b, label = m.groups()
            x1,x2=xs[a],xs[b]
            if a == b:
                draw.line((x1,y+35,x1+90,y+35,x1+90,y+65,x1,y+65),fill="#173c63",width=3)
                draw.text((x1+15,y-12),"\n".join(textwrap.wrap(label,35)),font=small,fill="#132a43")
            else:
                if arrow == "-->>":
                    for x in range(min(x1,x2),max(x1,x2),16):
                        draw.line((x,y+40,min(x+8,max(x1,x2)),y+40),fill="#173c63",width=2)
                else:
                    draw.line((x1,y+40,x2,y+40),fill="#173c63",width=3)
                sign=1 if x2>x1 else -1
                draw.polygon([(x2,y+40),(x2-sign*12,y+34),(x2-sign*12,y+46)],fill="#173c63")
                text="\n".join(textwrap.wrap(label,max(25,int(abs(x2-x1)/10))))
                box=draw.multiline_textbbox((0,0),text,font=small)
                tx=(x1+x2)/2-(box[2]-box[0])/2
                draw.rectangle((tx-4,y-12,tx+box[2]+4,y+box[3]-8),fill="#f7f9fc")
                draw.multiline_text((tx,y-12),text,font=small,fill="#132a43",align="center")
        else:
            label=re.sub(r"Note over [^:]+:\s*","",event)
            draw.rounded_rectangle((30,y-5,width-30,y+65),radius=6,fill="#e5edf7")
            draw.text((48,y+15),label,font=small,fill="#132a43")
    im.save(path.with_suffix(".png"))
