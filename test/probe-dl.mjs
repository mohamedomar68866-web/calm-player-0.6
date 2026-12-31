const s=await(await fetch('https://widget.sndcdn.com/widget-0-610f51841c4b.js')).text(),i=s.indexOf('sc-button-download",ModelClass');console.log('JS',s.slice(i-250,i+1700));
for(const k of ['isAudible:function','isAudible='])for(const q of [...s.matchAll(new RegExp(k,'g'))])console.log('JS A',s.slice(q.index,q.index+300));
const k=s.indexOf('show_download_button:e.');console.log('JS B',s.slice(k-900,k+700));
