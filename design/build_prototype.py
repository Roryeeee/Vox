import json
d = json.load(open("eagle.json"))
h, c = d["half"], d["center"]

AQUILA = f'''
<svg width="0" height="0" style="position:absolute" aria-hidden="true">
<symbol id="aquila" viewBox="0 0 200 200">
 <defs>
  <linearGradient id="brassG" x1="0" y1="0" x2="0" y2="1">
   <stop offset="0" stop-color="#D9FFE4"/><stop offset=".35" stop-color="#6BEB92"/>
   <stop offset=".7" stop-color="#27A055"/><stop offset="1" stop-color="#0F5A2C"/>
  </linearGradient>
  <linearGradient id="sheen" gradientUnits="userSpaceOnUse" x1="-120" y1="0" x2="-40" y2="70">
   <animate attributeName="x1" values="-140;300" dur="3.4s" repeatCount="indefinite"/>
   <animate attributeName="x2" values="-60;380" dur="3.4s" repeatCount="indefinite"/>
   <stop offset="0" stop-color="#fff" stop-opacity="0"/>
   <stop offset=".5" stop-color="#c8ffd9" stop-opacity=".38"/>
   <stop offset="1" stop-color="#fff" stop-opacity="0"/>
  </linearGradient>
  <g id="aqHalf">
   <path d="{h['wing']}"/><path d="{h['wing2']}"/><path d="{h['wingtop']}"/><path d="{h['neck']}"/>
   <path d="{h['head']}"/><path d="{h['beak']}"/><path d="{h['crest']}"/><path d="{h['leg']}"/>
  </g>
  <g id="aqAll">
   <use href="#aqHalf"/><use href="#aqHalf" transform="translate(200,0) scale(-1,1)"/>
   <path d="{c['tail']}"/><path d="{c['body']}"/><path d="{c['crown']}"/><path d="{c['cog']}"/>
  </g>
 </defs>
 <circle cx="100" cy="100" r="88" fill="none" stroke="#2F8A4C" stroke-width="1.2"/>
 <use href="#aqAll" fill="url(#brassG)" stroke="#03170a" stroke-width=".8"/>
 <g stroke="#03170a" stroke-width=".9" fill="none" stroke-linecap="round">
  <path d="{h['ribs']}"/><path d="{h['ribs']}" transform="translate(200,0) scale(-1,1)"/>
 </g>
 <path d="{c['skull']}" fill="#010603"/>
 <circle cx="95.5" cy="88" r="2.6" fill="#7DFF9A"/><circle cx="104.5" cy="88" r="2.6" fill="#7DFF9A"/>
 <circle cx="63" cy="40" r="2" fill="#010603"/><circle cx="137" cy="40" r="2" fill="#010603"/>
 <use href="#aqAll" fill="url(#sheen)"/>
</symbol>
</svg>
'''
html = open("proto_template.html").read().replace("%%AQUILA%%", AQUILA)
open("/home/navya/Vox/design/prototype.html", "w").write(html)
print(len(html))
