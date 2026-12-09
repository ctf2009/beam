"""System-level interaction view; rendered PNG for BookStack."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
import math

im=Image.new('RGB',(2000,1730),'#f5f8fc');d=ImageDraw.Draw(im)
font=ImageFont.truetype('C:/Windows/Fonts/segoeui.ttf',24)
bold=ImageFont.truetype('C:/Windows/Fonts/segoeuib.ttf',30)
title=ImageFont.truetype('C:/Windows/Fonts/segoeuib.ttf',40)
ink='#18334b'
def box(x,y,w,name,lines,color='#ffffff'):
    d.rounded_rectangle((x,y,x+w,y+160),radius=15,fill=color,outline='#7894af',width=2)
    d.text((x+18,y+16),name,font=bold,fill=ink)
    for i,t in enumerate(lines):
        assert d.textlength(t,font=font)<w-32,t
        d.text((x+18,y+63+i*32),t,font=font,fill=ink)
def edge(points,labels,pos,color='#42698b'):
    d.line(points,fill=color,width=4)
    x,y=points[-1];a=math.atan2(y-points[-2][1],x-points[-2][0])
    d.polygon([(x,y),(x-16*math.cos(a-.45),y-16*math.sin(a-.45)),(x-16*math.cos(a+.45),y-16*math.sin(a+.45))],fill=color)
    x,y=pos
    for i,t in enumerate(labels):
        yy=y+32*i;b=d.textbbox((x,yy),t,font=font)
        d.rectangle((b[0]-5,b[1]-3,b[2]+5,b[3]+3),fill='#f5f8fc')
        d.text((x,yy),t,font=font,fill=color)


d.text((55,30),'beam | interacting systems',font=title,fill=ink)
d.text((55,90),'Arrows show who calls whom. Responses return over the same connection.',font=font,fill=ink)
box(60,190,400,'Browser / React UI',['Users and administrators','Settings and search history'],'#e6f1ff')
box(680,190,450,'Cinemeta',['Movie and series metadata','Titles, years and episodes'],'#fff2dc')
box(60,530,400,'Stremio',['Select a movie or episode','Display streams; play media'],'#e6f1ff')
box(680,530,450,'beam',['Authenticate, discover, match','Return filtered stream URLs','SQLite: settings and caches'],'#e7f6f0')
box(1410,530,450,'Prowlarr',['Search configured indexers','Return releases and hashes'],'#e7f6f0')
box(1410,900,450,'Indexers',['Release listings and search','API or web integration'],'#fff2dc')
box(1410,1250,450,'FlareSolverr',['Optional challenge helper','Retrieves protected pages'],'#e7f6f0')
box(540,940,400,'Premiumize API',['Check cached hashes','Resolve files and links'],'#fff2dc')
box(980,940,400,'TorBox API',['Check cache; attach if cached','Read files; resolve links'],'#fff2dc')
box(60,1250,400,'Provider media / CDN',['Premiumize or TorBox media','Serves the selected video'],'#fff2dc')
edge([(460,270),(570,270),(570,560),(680,560)],['Session + CSRF'],(320,415))
edge([(460,610),(680,610)],['Stream request','Reply: streams'],(475,640))
edge([(905,530),(905,350)],['IMDb ID + type','Reply: metadata'],(930,410))
edge([(1130,610),(1410,610)],['Search queries','Reply: candidates'],(1150,645))
edge([(1635,690),(1635,900)],['Search','Reply: releases'],(1660,760))
edge([(1860,610),(1940,610),(1940,1330),(1860,1330)],[],(0,0))
edge([(1635,1250),(1635,1060)],['Fetch page','Reply: page'],(1660,1120))
d.text((1410,1450),'Helper used only for configured',font=font,fill=ink)
d.text((1410,1482),'challenge-protected routes.',font=font,fill=ink)
edge([(790,690),(790,800),(740,800),(740,940)],['Premiumize','configuration'],(550,820))
edge([(1020,690),(1020,800),(1180,800),(1180,940)],['TorBox','configuration'],(1210,820))
edge([(260,690),(260,1250)],['HTTPS video request','Reply: video bytes'],(285,1130),'#137c68')
d.text((540,1170),'One provider per configuration / installation.',font=font,fill=ink)
d.text((540,1210),'Private URLs return to Stremio through beam.',font=font,fill=ink)
d.text((540,1250),'Video travels directly from the provider to the player.',font=font,fill='#137c68')
d.text((540,1320),'Cached URLs are encrypted and scoped to the user.',font=font,fill=ink)
d.text((540,1360),'TorBox playback URLs can contain the account API key.',font=font,fill=ink)
d.rounded_rectangle((1410,180,1940,440),radius=12,fill='#fff2dc',outline='#7894af',width=2)
for i,line in enumerate(['PLANNED: optional MFA','Admin and user requirements: default off','Dismissible admin security reminder','Current deployment still requires MFA.']):
    d.text((1430,205+i*52),line,font=font,fill=ink)
d.text((60,1600),'Cached-only: beam never initiates an uncached transfer. Cache hits can skip upstream calls.',font=font,fill=ink)
d.text((60,1650),'Blue: clients. Green: self-hosted services. Amber: external services; the MFA card is a planned change.',font=font,fill=ink)
im.save(Path(__file__).resolve().parents[1]/'docs/diagrams/beam-system-interactions.png')
