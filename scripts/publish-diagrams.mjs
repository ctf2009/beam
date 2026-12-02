import fs from 'node:fs';
import path from 'node:path';
// Credentials remain outside the repository and are never printed.
const configPath = process.env.BOOKSTACK_CREDENTIAL_FILE;
if (!configPath) throw new Error('Set BOOKSTACK_CREDENTIAL_FILE');
const c = JSON.parse(fs.readFileSync(configPath, 'utf8')).desktop;
const auth = 'Token ' + c.BOOKSTACK_TOKEN_ID + ':' + c.BOOKSTACK_TOKEN_SECRET;
const results = [];
for (let i=1;i<=6;i++) {
  const file = path.resolve('docs/diagrams/d'+i+'.png');
  const form = new FormData();
  form.set('type','gallery');
  form.set('uploaded_to', String(i<=4?453:455));
  form.set('name','Beam sequence '+i);
  form.set('image',new Blob([fs.readFileSync(file)],{type:'image/png'}),path.basename(file));
  const response = await fetch(c.BOOKSTACK_BASE_URL+'/api/image-gallery',{method:'POST',headers:{Authorization:auth},body:form});
  if (!response.ok) throw new Error('Upload failed '+response.status);
  const result = await response.json();
  results.push({number:i,url:result.url,id:result.id});
}
fs.writeFileSync('docs/diagrams/uploaded.json',JSON.stringify(results,null,2));
console.log(JSON.stringify(results));
