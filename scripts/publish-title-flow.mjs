import fs from 'node:fs';
const c = JSON.parse(fs.readFileSync(process.env.BOOKSTACK_CREDENTIAL_FILE,'utf8')).desktop;
const results=[];
for (const name of ['Search_or_browse_to_Beam','Selecting_a_series_episode']) {
  const form = new FormData();
  form.set('type','gallery'); form.set('uploaded_to','458'); form.set('name',name.replaceAll('_',' '));
  form.set('image',new Blob([fs.readFileSync('docs/diagrams/'+name+'.png')],{type:'image/png'}),name+'.png');
  const r=await fetch(c.BOOKSTACK_BASE_URL+'/api/image-gallery',{method:'POST',headers:{Authorization:'Token '+c.BOOKSTACK_TOKEN_ID+':'+c.BOOKSTACK_TOKEN_SECRET},body:form});
  if(!r.ok) throw new Error('Upload failed '+r.status);
  const v=await r.json();results.push({name,url:v.url,id:v.id});
}
console.log(JSON.stringify(results));
