const [port, cmd, input] = process.argv.slice(2);
const endpoint = 'http://127.0.0.1:' + +port;
let target;
let lastTabState = 'debugging endpoint not ready';
const deadline = Date.now() + 30000;
while (Date.now() < deadline) {
  try {
    const response = await fetch(endpoint + '/json/list', {signal: AbortSignal.timeout(1200)});
    if (!response.ok) throw Error('HTTP ' + response.status);
    const targets = await response.json();
    target = targets.find(t => t.type === 'page' && t.webSocketDebuggerUrl);
    if (target) break;
    lastTabState = 'waiting for a debuggable page; targets: ' + targets.map(t => t.type).join(', ');
  } catch (e) {
    lastTabState = String(e);
  }
  await new Promise(resolve => setTimeout(resolve, 250));
}
if (!target) throw Error('No Chrome tab after 30s: ' + lastTabState);
const ws = new WebSocket(target.webSocketDebuggerUrl);
const ready = new Promise((res, rej) => {ws.onopen=res;ws.onerror=rej;});
await ready;
let last = 0;
function send(method, params = {}) {
  return new Promise((resolve,reject) => {
    const id = ++last;
    const to = setTimeout(() => {ws.removeEventListener('message', listen);reject(new Error(method + ' timeout'));}, 8000);
    function listen(e) {
      const result = JSON.parse(e.data);
      if (result.id!==id) return;
      clearTimeout(to);ws.removeEventListener('message',listen);
      if(result.error) reject(Error(JSON.stringify(result.error)));else resolve(result.result);
    }
    ws.addEventListener('message',listen);ws.send(JSON.stringify({id,method,params}));
  });
}
async function evaluate(expression) {
  const result = await send('Runtime.evaluate',{expression,returnByValue:true});
  return result.result?.value;
}
try {
  if (cmd==='open') {
    await send('Page.bringToFront');
    const n = await send('Page.navigate',{url:input});
    if (n.errorText) throw Error(n.errorText);
    let found;
    for(let i=0;i<35;i++) {
      await new Promise(r=>setTimeout(r,350));
      try {
        found=await evaluate(`(() => {
          if (document.readyState === 'loading') return null;
          const isYahoo = /.yahoo.co.jp$/.test(location.hostname);
          if (${JSON.stringify(input.startsWith('https:'))} !== isYahoo) return null;
          const el = Array.from(document.querySelectorAll('input[name=p], input[type=search], input[role=searchbox], textarea[name=p], input:not([type])')).find(e=>e.getBoundingClientRect().width>0&&!e.disabled&&!e.readOnly);
          if (!el) return null;
          el.focus();
          if(document.activeElement!==el) return null;
          return {url:location.href, name:el.name, type:el.type};
        })()`);
        if(found) break;
      } catch {}
    }
    if (!found) throw Error('No focused search input at ' + input);
    console.log(JSON.stringify(found));
  } else if (cmd==='value') {
    const value=await evaluate('document.activeElement?.value ?? null');
    if(value===null||value===undefined) throw Error('Search field is no longer focused');
    console.log(value);
  }
} finally {ws.close();}
