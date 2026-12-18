// Cache first, update in the background: the app opens at once from the saved copy, even when the
// network hangs instead of failing (some phones, e.g. Xiaomi, keep a dead connection "up"), and a
// new version saved while online shows the next time the app is opened.
const C='calm-v24',F=['./','index.html','manifest.json','icon-192.png','icon-512.png'];
self.addEventListener('install',e=>e.waitUntil(caches.open(C).then(c=>c.addAll(F.map(u=>new Request(u,{cache:'reload'})))).then(()=>self.skipWaiting())));
self.addEventListener('activate',e=>e.waitUntil(caches.keys().then(k=>Promise.all(k.filter(x=>x!==C).map(x=>caches.delete(x)))).then(()=>self.clients.claim())));
self.addEventListener('fetch',e=>{
  const q=e.request,u=new URL(q.url);
  if(u.origin!==location.origin||q.method!=='GET')return;
  const nav=q.mode==='navigate',scope=new URL(self.registration.scope).pathname;
  // the page itself (also with ?text=… from sharing) is always the saved index.html
  const shell=nav&&(u.pathname===scope||u.pathname===scope+'index.html');
  const update=fetch(shell?scope:q.url,{cache:'no-cache'}).then(r=>{
    if(r.ok&&r.status===200&&r.type==='basic'){
      const a=r.clone(),b=r.clone();
      return caches.open(C).then(x=>shell?Promise.all([x.put('index.html',a),x.put('./',b)]):x.put(q,a)).then(()=>r,()=>r);
    }
    return r;
  });
  e.waitUntil(update.catch(()=>{}));
  // nothing saved yet: wait for the network, but not forever (a dead connection may never answer)
  const late=()=>new Promise((_,no)=>setTimeout(()=>no(new Error('timeout')),8000));
  e.respondWith(caches.match(shell?'index.html':q,{ignoreSearch:true})
    .then(r=>r||Promise.race([update,late()]).catch(()=>nav?caches.match('index.html').then(i=>i||Response.error()):Response.error())));
});
