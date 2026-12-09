"""Publishable documentation from sanitised recorded probes; makes no model calls."""
from pathlib import Path
import json,html
root=Path(__file__).resolve().parents[1]
reports=json.loads((root/'.local/probes/clairic-grand-tour-comparison.json').read_text(encoding='utf-8'))
parts=[]
def p(s): parts.append('<p>'+s+'</p>')
def h(s): parts.append('<h2>'+s+'</h2>')
def code(v): parts.append('<pre><code>'+html.escape(v if isinstance(v,str) else json.dumps(v,indent=2))+'</code></pre>')
p('<strong>Agreed optional integration; not implemented in Beam.</strong> Recorded API experiments on 2 December 2026 succeeded. They did not alter live playback. This page separates those observations from the proposed production behaviour. The model is Cloudflare <strong>Clairic</strong> (<code>@cf/cloudflare/clairic</code>).')
h('Purpose and position in the flow')
p('Clairic helps interpret filenames and folder context returned by Premiumize <code>transfer/directdl</code>. It does not search for torrents, determine Premiumize cache availability, inspect video contents or replace Cinemeta. Beam retains ownership of identity validation, preferences and the final stream response.')
code('Premiumize directdl response\n  -> retain links privately in Beam\n  -> parse file information\n  -> optional Clairic extraction using filenames + expected metadata\n  -> validate usable extracted facts with Beam rules\n  -> accumulate validated file options\n  -> existing filtering, cache writes and Stremio response')
p('The helper can serve movies, individual episodes and season-pack files. For packs, it feeds the per-episode map described in <a href="https://bookstack.example-tailnet.ts.net/link/469">Flow 3</a>; it does not introduce a second pack pipeline. Each file must be compared with the appropriate episode metadata, not all against the originally requested episode. Movie use is intended but has not yet been tested here.')
h('Configuration and failure behaviour')
p('One admin-managed Cloudflare Account ID and Workers AI API token are shared by the service. Users do not supply their own credentials. Manage these through the admin UI and persist them in SQLite, encrypting the token at rest. A service enable/disable control is planned. No credentials or a disabled integration means no calls to Clairic.')
p('Operational defaults such as endpoint, model and timeout belong in <code>application.properties</code>, with environment-variable overrides. The Account ID and token are not stored in application.properties. Exact defaults and the admin API have not been implemented or finalised.')
p('A timeout, network failure, authentication failure, quota/rate-limit failure, malformed response or unusable extraction must not fail playback: ignore the AI result and continue with ordinary parsing/validation. A failed optional helper does not make an otherwise invalid file acceptable. Valid extracted conflicting evidence is different from a failed call: Beam must apply its mismatch rules.')
p('Send only filenames, necessary folder context and relevant expected metadata. Do not send Premiumize credentials, playable links, Beam API keys or user identities. Treat filenames as untrusted data, not instructions. Never copy missing filename facts from expected metadata. The credential used in local experiments remains outside the repository; it is not production configuration.')
h('1. Expected metadata plus actual filename')
p('Fresh Cinemeta response mapped for the new Grand Tour series. This is Beam’s expected object, not raw Cinemeta JSON:')
expected=json.loads(reports[0]['input']['state'])['expected']
code(expected)
p('The observed old episode filename was:')
code(json.loads(reports[0]['input']['state'])['filename'])
p('Its S01E03 numbering agrees, but its embedded episode title differs. The filename does not contain 2016, so extracting a 2016 year would be inventing information. We also tested a separate synthetic filename with an explicit 2016 year.')
h('2. Exact experimental API request')
code('POST https://api.cloudflare.com/client/v4/accounts/ACCOUNT_ID/ai/run/@cf/cloudflare/clairic\nAuthorization: Bearer WORKERS_AI_TOKEN\nContent-Type: application/json')
p('Actual test body with no credentials. <code>state</code> is a JSON-encoded string holding the expected object and filename; <code>fields</code> defines the outputs requested. The final match field was an experiment, not an accepted production authority:')
code(reports[0]['input'])
h('3. Observed responses: matches, conflicts and uncertainty')
labels={
 'observed_old_episode':('Observed old episode name','Expected Beam action: reject the explicit episode-title conflict. Clairic itself returned null, not false.'),
 'observed_2026_episode':('Observed 2026 filename','Consistent evidence: year and S01E03 agree. Continue through the other Beam checks; this alone does not prove the video contents.'),
 'synthetic_explicit_2016':('Synthetic explicit 2016 year','Expected Beam action: reject the explicit 2016 versus 2026 year conflict.'),
 'synthetic_ambiguous':('Synthetic filename without year or episode name','Insufficient evidence to distinguish the two series from filename alone. Do not treat null as a positive match; retain normal validation and its existing ambiguity limitations.')}
for r in reports:
 label,action=labels[r['case']]
 parts.append('<h3>'+label+'</h3>')
 code(json.loads(r['input']['state'])['filename'])
 result=r['response']['result']
 excerpt={'result':{'answers':{k:{'value':v.get('value'),'confidence':v.get('confidence'),'valid':v.get('valid'),'complete':v.get('complete')} for k,v in result['answers'].items()},'truncated':result['truncated'],'usage':result['usage']},'success':r['response']['success']}
 code(excerpt)
 p('Observed response excerpt; omitted decoder/raw/span fields. Elapsed time: '+str(r['elapsedSeconds'])+' seconds. '+action)
h('4. How Beam should interpret the outcomes')
parts.append('<table><thead><tr><th>Outcome</th><th>Meaning</th><th>Beam behaviour</th></tr></thead><tbody><tr><td>Usable, consistent extraction</td><td>Facts agree with expected metadata.</td><td>Continue normal checks; do not bypass validation or preferences.</td></tr><tr><td>Usable conflicting extraction</td><td>Explicit wrong year, identity or episode title.</td><td>Reject that file using Beam rules, even if the model match field is uncertain.</td></tr><tr><td>Missing fields / uncertain match</td><td>Input does not establish the fact.</td><td>Do not fill from expected metadata or treat uncertainty as a match. Continue with normal evidence and validation.</td></tr><tr><td>Invalid/incomplete result or failed call</td><td>Optional helper cannot supply usable evidence.</td><td>Ignore the helper result and use the ordinary parsing path.</td></tr></tbody></table>')
p('“Refusal” here means Beam declining a file because it conflicts with metadata, not a model safety refusal. No model safety refusal was observed. The old-episode test demonstrates why these distinctions matter: extraction succeeded, but the model’s overall comparison was uncertain despite a clear title conflict.')
code('Expected episode: It\'s OK to Be Kei\nExtracted filename episode: Opera.Art.and.Donuts\nNormalise punctuation/case, compare titles\nBeam decision: reject this candidate file')
p('Confidence fields are model-reported scores, not measured guarantees of correct episode matching. Do not describe 0.99 as a verified 99% accuracy rate. Extraction grounding, acceptance thresholds and evidence-merging details still require evaluation before implementation.')
h('Evidence and remaining decisions')
p('Four controlled comparisons used one expected episode: two previously observed filenames and two synthetic controls. They all returned HTTP 200, with latencies from 0.80 to 1.68 seconds. Missing filename years and episode names were left null. The explicit 2016 filename was rejected by the model; the real old-title file produced an uncertain overall verdict. This is a small test, not a general accuracy benchmark.')
p('Recorded sanitised evidence: <code>.local/probes/clairic-grand-tour-comparison.json</code>; reproducing test script: <code>.local/test-clairic-comparison.py</code>. No model calls are made by the documentation generator.')
p('Agreed: optional service-wide admin credential, encrypted token, no credentials means no calls, failure falls back to normal processing. Still open: use on every eligible file or parser-unresolved cases only; timeout and work budgets; batching pack files; extraction acceptance/grounding rules; cache invalidation when the helper configuration changes. No new cache structure or strict missing-year policy is agreed here.')
p('Reference: <a href="https://developers.cloudflare.com/workers-ai/models/clairic/">Cloudflare Clairic model and request format</a>. See <a href="https://bookstack.example-tailnet.ts.net/link/485">Beam validation rules</a> and <a href="https://bookstack.example-tailnet.ts.net/link/473">provider and playback architecture</a>.')
(root/'docs/clairic-validation.html').write_text('\n'.join(parts),encoding='utf-8')
