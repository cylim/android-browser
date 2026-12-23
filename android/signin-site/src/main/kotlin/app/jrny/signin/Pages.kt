package app.jrny.signin

/** The HTML and scripts of the site's pages. Scripts avoid `$`, so they sit in raw strings as they are. */
internal object Pages {

    private const val STYLE = """
        body{font:16px/1.45 system-ui,sans-serif;margin:0;padding:0 16px 32px;max-width:40rem;color:#1b1b1b;background:#fafafa}
        header{margin:0 -16px 16px;padding:12px 16px;color:#fff}
        header b{display:block;font-size:1.4rem} header small{opacity:.85}
        .app{background:#00695c} .forum{background:#6a1b9a} .accounts{background:#bf360c} .index{background:#37474f}
        label{display:block;margin:8px 0} input:not([type=checkbox]){display:block;width:100%;box-sizing:border-box;font:inherit;padding:8px}
        button{font:inherit;padding:10px 16px;margin:6px 0}
        table{border-collapse:collapse;width:100%} th,td{text-align:left;padding:6px 4px;border-bottom:1px solid #ddd;vertical-align:top}
        th{font-weight:normal;color:#555;width:55%} td{font-weight:600}
        .big{position:fixed;left:16px;right:16px;top:30%;height:40%;width:calc(100% - 32px);font-size:1.3rem}
        .frame{position:fixed;left:16px;right:16px;top:30%;height:40%;width:calc(100% - 32px);border:2px dashed #bf360c}
        .note{color:#555;font-size:.9rem} .error{color:#b00020}
        @media (prefers-color-scheme:dark){body{background:#121212;color:#eee} th{color:#aaa} th,td{border-color:#333} .note{color:#aaa}}
    """

    fun page(title: String, header: Header, body: String, script: String = "", status: Int = 200): Response = Response(
        status,
        "<!doctype html><html><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>" +
            "<title>${html(title)}</title><style>$STYLE</style></head><body>" +
            "<header class=${header.css}><b>${html(header.title)}</b><small>${html(header.host)} · a test site for Okapi, with made-up Accounts only</small></header>" +
            body + (if (script.isEmpty()) "" else "<script>$script</script>") + "</body></html>",
    )

    /** What the colored bar at the top of a page names, so a person sees which site they are on. */
    data class Header(val title: String, val host: String, val css: String)

    /** `var name="value",...;` for a script, from [values]. */
    fun vars(vararg values: Pair<String, String>): String = values.joinToString(",", "var ", ";") { (name, value) -> "$name=\"${jsEscape(value)}\"" }

    val accountList = "<p class=note>Accounts: " + ACCOUNTS.joinToString(", ") { it.username } +
        ". Each password is the username and <code>-password</code>, such as <code>ana-password</code>.</p>"

    /** Names of the Accounts, as a script's object. */
    val names = "var NAMES={" + ACCOUNTS.joinToString(",") { "\"${it.username}\":\"${jsEscape(it.name)}\"" } + "};"

    /**
     * IndexedDB as a key-value store, and the check of a token kept in the page: the access token
     * asks the server who it is, and an expired one is swapped for a new pair with its refresh
     * token first. The status page and the service worker both load it.
     */
    const val TOKENS_JS = """
        function idb(name){return new Promise(function(ok,no){var r=indexedDB.open(name,1);r.onupgradeneeded=function(){r.result.createObjectStore('kv')};r.onsuccess=function(){ok(r.result)};r.onerror=function(){no(r.error)}})}
        function idbGet(name,key){return idb(name).then(function(db){return new Promise(function(ok,no){var q=db.transaction('kv').objectStore('kv').get(key);q.onsuccess=function(){ok(q.result||null)};q.onerror=function(){no(q.error)}})})}
        function idbPut(name,key,value){return idb(name).then(function(db){return new Promise(function(ok,no){var t=db.transaction('kv','readwrite');var s=t.objectStore('kv');if(value)s.put(value,key);else s.delete(key);t.oncomplete=function(){ok()};t.onerror=function(){no(t.error)}})})}
        function me(access){return fetch('/api/me',{headers:{Authorization:'Bearer '+access}})}
        async function signedInWith(load,save){
          var t=await load();if(!t)return null;
          var r=await me(t.access);
          if(r.status===401){
            var n=await fetch('/api/refresh',{method:'POST',body:new URLSearchParams({refresh:t.refresh})});
            if(!n.ok){await save(null);return null}
            t=await n.json();await save(t);r=await me(t.access);
          }
          return r.ok?(await r.json()).account:null;
        }
        async function revokeWith(load,save){var t=await load();if(t)await fetch('/api/revoke',{method:'POST',body:new URLSearchParams({refresh:t.refresh})});await save(null)}
    """

    /** A service worker that keeps its own token pair in its own IndexedDB and answers `/sw/me` with it. */
    const val SW_JS = """
        importScripts('/tokens.js');
        function load(){return idbGet('sw-tokens','token')}
        function save(t){return idbPut('sw-tokens','token',t)}
        self.addEventListener('install',function(){self.skipWaiting()});
        self.addEventListener('activate',function(e){e.waitUntil(clients.claim())});
        self.addEventListener('message',function(e){
          var done=e.data.signOut?revokeWith(load,save):save(e.data.token);
          e.waitUntil(done.then(function(){e.ports[0].postMessage('done')}));
        });
        self.addEventListener('fetch',function(e){
          if(new URL(e.request.url).pathname!=='/sw/me')return;
          e.respondWith(signedInWith(load,save).then(function(a){return new Response(JSON.stringify({account:a}),{headers:{'Content-Type':'application/json'}})}));
        });
    """

    /** Fills in the rows the page checks itself, then its summary and title, and marks the body ready. */
    const val STATUS_JS = """
        var local={load:function(){return Promise.resolve(JSON.parse(localStorage.getItem('token')||'null'))},save:function(t){if(t)localStorage.setItem('token',JSON.stringify(t));else localStorage.removeItem('token');return Promise.resolve()}};
        var db={load:function(){return idbGet('tokens','token')},save:function(t){return idbPut('tokens','token',t)}};
        function worker(){return navigator.serviceWorker&&navigator.serviceWorker.controller}
        function tell(message){return new Promise(function(ok){var c=new MessageChannel();c.port1.onmessage=ok;worker().postMessage(message,[c.port2])})}
        function cell(kind){return document.querySelector('[data-kind="'+kind+'"] td')}
        function show(kind,account){var td=cell(kind);td.dataset.account=account||'';td.textContent=account?NAMES[account]+' ('+account+')':'signed out'}
        function check(kind,work){return work().then(function(a){show(kind,a)},function(e){var td=cell(kind);td.dataset.account='';td.className='error';td.textContent='error: '+e})}
        Promise.all([
          check('local',function(){return signedInWith(local.load,local.save)}),
          check('idb',function(){return signedInWith(db.load,db.save)}),
          check('sw',function(){return worker()?fetch('/sw/me').then(function(r){return r.json()}).then(function(j){return j.account}):Promise.resolve(null)}),
          check('basic',function(){return fetch('/basic/me').then(function(r){return r.json()}).then(function(j){return j.account})})
        ]).then(function(){
          var who=[];document.querySelectorAll('td[data-account]').forEach(function(td){var a=td.dataset.account;if(a&&who.indexOf(a)<0)who.push(a)});
          var text=who.length?who.map(function(a){return NAMES[a]}).join(' and '):'nobody';
          document.getElementById('summary').textContent=who.length>1?'Signed in as more than one Account: '+text:(who.length?'Signed in as '+text:'Signed out');
          document.title=SITE+': '+(who.length?who.join(' + '):'signed out');
          document.body.dataset.ready='1';
        });
        document.getElementById('signout').onsubmit=async function(e){
          e.preventDefault();var form=e.target;
          var tokens=[];[await local.load(),await db.load()].forEach(function(t){if(t)tokens.push(t.refresh)});
          await local.save(null);await db.save(null);if(worker())await tell({signOut:true});
          form.revoke.value=tokens.join(',');form.submit();
        };
    """

    /** The token sign-in: one pair for localStorage, one for IndexedDB and one for the service worker. */
    const val TOKEN_SIGNIN_JS = """
        document.getElementById('signin').onsubmit=async function(e){
          e.preventDefault();
          var r=await fetch('/api/login',{method:'POST',body:new URLSearchParams(new FormData(e.target))});
          if(!r.ok){document.getElementById('error').textContent='Wrong username or password.';document.title='Tokens: refused';return}
          var t=await r.json();
          localStorage.setItem('token',JSON.stringify(t.local));
          await idbPut('tokens','token',t.idb);
          try{
            await navigator.serviceWorker.register('/sw.js');
            var reg=await navigator.serviceWorker.ready;
            await new Promise(function(ok){var c=new MessageChannel();c.port1.onmessage=ok;reg.active.postMessage({token:t.sw},[c.port2])});
          }catch(err){document.getElementById('error').textContent='No service worker: '+err}
          location.href='/';
        };
    """

    /** The page that opened the provider in a window or a frame takes its code to the server. */
    const val MESSAGE_SIGNIN_JS = """
        window.addEventListener('message',function(e){
          if(e.origin!==PROVIDER||!e.data)return;
          if(!e.data.code){document.title=TITLE+': '+e.data.error;document.getElementById('result').textContent='Not signed in: '+e.data.error;return}
          fetch('/callback/message',{method:'POST',body:new URLSearchParams({how:HOW,code:e.data.code,state:e.data.state})}).then(function(r){
            if(r.ok)location.href='/';else{document.title=TITLE+': refused';document.getElementById('result').textContent='The server refused the code.'}
          });
        });
    """

    const val POPUP_JS = """
        document.getElementById('go').onclick=function(){window.open(AUTHORIZE,'accounts','popup,width=480,height=640')};
    """

    /** The provider's window hands its code to the page that opened it, then closes itself. */
    const val POPUP_DONE_JS = """
        if(window.opener){window.opener.postMessage({code:CODE,state:STATE},CLIENT);document.title='Signed in, closing';setTimeout(function(){window.close()},300)}
        else{document.title='Signed in';document.getElementById('result').textContent='No page opened this window to sign in.'}
    """

    /**
     * The provider's button in another site's frame. Its cookies are the frame's own there, so it
     * asks for access to its real ones first, then asks its server for a code. On load it asks
     * once without access, marked `probe=unasked`, so the server sees which cookies the frame has
     * before it is allowed.
     */
    const val BUTTON_JS = """
        function say(text){document.getElementById('result').textContent=text}
        fetch('/button/code?probe=unasked&client='+encodeURIComponent(CLIENT_HOST),{credentials:'include'});
        document.getElementById('go').onclick=function(){
          document.requestStorageAccess().then(function(){
            return fetch('/button/code?client='+encodeURIComponent(CLIENT_HOST),{credentials:'include'}).then(function(r){return r.json()}).then(function(j){
              if(j.code){say('Signing in as '+j.account);parent.postMessage({code:j.code,state:STATE},CLIENT)}
              else{say('Not signed in to Accounts');parent.postMessage({error:j.error},CLIENT)}
            });
          },function(){say('Access to cookies refused');parent.postMessage({error:'refused'},CLIENT)});
        };
    """
}
