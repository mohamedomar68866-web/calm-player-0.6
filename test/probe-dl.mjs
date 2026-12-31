const UA={'User-Agent':'Mozilla/5.0 (Android 14; Mobile; rv:150.0) Gecko/150.0 Firefox/150.0'};
const w=await(await fetch('https://w.soundcloud.com/player/?url=https%3A//api.soundcloud.com/tracks/2454992655&download=true',{headers:UA})).text();
for(const m of w.matchAll(/src="([^"]+\.js)"/g)){const s=await(await fetch(new URL(m[1],'https://w.soundcloud.com'),{headers:UA})).text(),n=m[1].split('/').pop();
 for(const k of ['trackDownload','downloadable','DownloadButton','sc-button-download','isMobile','redirectUri','downloadUrl'])for(const q of [...s.matchAll(new RegExp(k,'gi'))].slice(0,8))console.log('JS',n,k,'::',s.slice(Math.max(0,q.index-260),q.index+320).replace(/\s+/g,' '))}
