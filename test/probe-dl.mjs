const D={'User-Agent':'Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:150.0) Gecko/20100101 Firefox/150.0'},M={'User-Agent':'Mozilla/5.0 (Android 14; Mobile; rv:150.0) Gecko/150.0 Firefox/150.0'};
for(const [nm,UA] of [['phone',M],['desktop',D]]){
 const w=await(await fetch('https://w.soundcloud.com/player/?url=https%3A//api.soundcloud.com/tracks/2454992655&download=true',{headers:UA})).text();
 const src=[...w.matchAll(/src="([^"]+\.js)"/g)].map(m=>new URL(m[1],'https://w.soundcloud.com').href);console.log('JS',nm,src.map(x=>x.split('/').pop()).join(' '),'html has download:',(w.match(/.{40}download.{40}/gi)||[]).slice(0,5).join(' ## '));
 const seen=new Set();for(const u of src){const s=await(await fetch(u,{headers:UA})).text(),n=u.split('/').pop();
  const js=s.replace(/\.sc-button[^{}"']*\{[^}]*\}/g,'');const hits=[...js.matchAll(/download/gi)];console.log('JS',nm,n,s.length,'download x',hits.length);
  for(const q of hits){const x=js.slice(Math.max(0,q.index-70),q.index+90).replace(/\s+/g,' ');if(/sc-button-|background/.test(x)||seen.has(x))continue;seen.add(x);console.log('JS  ',x)}
  for(const q of [...s.matchAll(/show_playcount|\bbuying\b/g)].slice(0,4))console.log('JS PARAM',s.slice(Math.max(0,q.index-300),q.index+300).replace(/\s+/g,' '));
  for(const q of [...s.matchAll(/\+"-[^"]{0,4}"\+\{[^}]{0,400}\}|chunk[^"']{0,60}\.js/gi)].slice(0,4))console.log('JS CHUNK',q[0].slice(0,300))}}
