#!/usr/bin/env python3
# 从 App 内置页面 app/src/main/assets/index.html 生成网页版 web/index.html
# 网页版保留：单图混淆/还原、批量处理、历史记录、外观/强调色/导航动效设置；
# 隐藏依赖 Android 原生桥的功能：视频、表情包/图夹、图夹缓存、在线更新、应用内备份导入导出。
import os, re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, 'app', 'src', 'main', 'assets', 'index.html')
DST = os.path.join(ROOT, 'web', 'index.html')

html = open(SRC, encoding='utf-8').read()

# 1) 标题
html = re.sub(r'<title>.*?</title>', '<title>小番茄图片混淆 · 网页版</title>', html, count=1)

# 2) head 注入 manifest / 图标 / 网页版样式
head_add = '''<link rel="manifest" href="./manifest.webmanifest">
<link rel="icon" href="./icon.svg" type="image/svg+xml">
<meta name="theme-color" content="#4f46e5">
<style id="web-only-style">
  /* 网页版：隐藏依赖 Android 原生桥的入口 */
  .tb[data-p="video"]{display:none!important}
  #pageVideo{display:none!important}
  #verCard,#extBqCard,#extTjCard,#cacheCard,#recSum,#pageChgBtn{display:none!important}
  #favSeg{display:none!important}
</style>
</head>'''
html = html.replace('</head>', head_add, 1)

# 3) 移除底部导航的视频入口（页面 DOM 保留但被 CSS 隐藏，switchPage 不报错）
html = re.sub(r'\s*<button class="tb" data-p="video"[^>]*>.*?</button>\s*', '\n  ', html, count=1, flags=re.S)

# 3.4) 网页版我的收藏默认且仅显示本机历史图片收藏
html = html.replace("const FAV={bq:[],tj:[],rec:[],tab:'rec',open:false};",
                    "const FAV={bq:[],tj:[],rec:[],tab:'rec',open:false};")
html = html.replace("const tv=localStorage.getItem('xfq_fav_tab'); FAV.tab=(tv==='tj'||tv==='bq'||tv==='rec')?tv:'rec';",
                    "FAV.tab='rec';")

# 3.5) 批量页有效图片数量：App 里按原生缓存序号 idx 判断，网页版用内存 dataURL(src) 也要算有效
html = html.replace("const usable=batchList.filter(x=>x.idx!=null).length;",
                    "const usable=batchList.filter(x=>x.idx!=null||x.src).length;")

# 4) 注入网页版适配脚本（放在主脚本之后）
web_js = r'''
<script id="web-adapt">
(function(){
  const $=id=>document.getElementById(id);
  function setBtnText(id,t){
    const b=$(id); if(!b) return;
    const n=b.lastChild;
    if(n&&n.nodeType===3) n.nodeValue=' '+t; else b.appendChild(document.createTextNode(' '+t));
  }
  // 顶栏版本徽标：改为静态「网页版」，去掉检查更新点击
  const vb=$('verBadge');
  if(vb){
    const c=vb.cloneNode(true);
    c.textContent='网页版'; c.title='小番茄图片混淆 · 网页版';
    c.style.pointerEvents='none';
    vb.replaceWith(c);
  }
  // 移除原生功能入口
  ['extBqCard','extTjCard','cacheCard','verCard'].forEach(id=>{const e=$(id); if(e) e.remove();});
  const ac=$('autoCheck'); if(ac){ const row=ac.closest('.listrow'); if(row) row.remove(); }
  const pc=$('pageChgBtn'); if(pc) pc.remove();
  // 网页版我的收藏只展示本机历史图片收藏
  const ftip=document.querySelector('#pageFav .tip');
  if(ftip) ftip.innerHTML='<b>说明：</b>收藏仅保存在本机浏览器，不会同步云端。取消收藏或清空收藏不会删除历史记录中的图片。';
  // 我的页文案
  const rp=$('pageRec');
  if(rp){
    const sub=rp.querySelector('.pageHead p'); if(sub) sub.textContent='历史记录与偏好设置';
    const tip=rp.querySelector('.tip');
    if(tip) tip.innerHTML='<b>说明：</b>网页版所有图片都在浏览器本地处理，不会上传；历史记录保存在本机浏览器（IndexedDB）中，清理浏览器站点数据会一并清除。';
  }
  // 单图页：保存/分享文案与网页版提示
  setBtnText('save','下载图片');
  const stip=document.querySelector('#pageMain .tip');
  if(stip) stip.innerHTML='<b>提示：</b>全部在本地浏览器处理，不上传；还原请保存 PNG；随机置乱需相同种子（Hilbert/Arnold 无需）。图片记录默认自动存入「历史记录」，可在历史记录页关闭自动保存或手动存入。';
  // 批量页提示与「保存到相册」→「下载」
  const btip=document.querySelector('#pageBatch .tip');
  if(btip) btip.innerHTML='<b>提示：</b>选好图后点「批量混淆」或「批量还原」；完成后点「全部下载」逐张保存（浏览器可能询问是否允许下载多个文件）。还原请保存 PNG，随机置乱需相同种子。';
  if(typeof bRender==='function'){
    const _br=bRender;
    bRender=function(){
      _br.apply(this,arguments);
      const svt=$('bsaveTxt');
      if(svt){
        let t=svt.textContent||'';
        t=t.replace('全部保存到相册','全部下载').replace(/^保存 (\d+) 张到相册$/,'下载 $1 张').replace('保存到相册','下载');
        svt.textContent=t;
      }
    };
    try{ bRender(); }catch(e){}
  }
  // 网页分享：优先系统分享（Web Share），不支持则直接下载
  window.shareImageData=function(data,ext){
    try{
      const blob=dataURLtoBlob(data);
      const file=new File([blob],'xiaofanqie.'+(ext==='png'?'png':'jpg'),{type:blob.type||('image/'+(ext==='png'?'png':'jpeg'))});
      if(navigator.canShare&&navigator.share&&navigator.canShare({files:[file]})){
        navigator.share({files:[file],title:'小番茄图片混淆'}).then(()=>{ try{status('已分享',true);}catch(e){} }).catch(()=>{});
        return true;
      }
    }catch(e){}
    try{
      const a=document.createElement('a');
      a.href=data; a.download='xiaofanqie.'+(ext==='png'?'png':'jpg'); a.click();
      try{status('浏览器不支持直接分享，已下载图片',true);}catch(e){}
      return true;
    }catch(e){ return false; }
  };
  // 帮助页：移除原生功能说明，更新通用说明
  document.querySelectorAll('#pageHelp .helpTitle').forEach(t=>{
    const x=t.textContent.trim();
    if(x==='视频'||x==='表情包与图夹'){
      const card=t.nextElementSibling;
      if(card&&card.classList.contains('helpCard')) card.remove();
      t.remove();
    }
  });
  const helpWrap=document.querySelector('#pageHelp .helpWrap');
  if(helpWrap){
    helpWrap.querySelectorAll('.helpItem').forEach(it=>{
      const b=it.querySelector('b'); if(!b) return;
      const nm=b.textContent.trim(), p=it.querySelector('p');
      if(nm==='数据与更新'&&p) p.innerHTML='网页版所有图片都在浏览器本地处理，不会上传；历史记录保存在本机浏览器中。建议定期保留本站数据，清理站点数据会同时清空历史记录。';
      if(nm==='历史记录'&&p) p.textContent='图片处理结果默认自动保存在本机浏览器的历史中，可在历史记录页顶部关闭「自动保存处理结果」，关闭后需在结果页手动点「存入历史记录」。记录可点铅笔自定义名称、收藏或归入自定义分类，并按名称、分类、收藏、日期或算法筛选；点记录可恢复继续处理，点图片可放大。收藏的图片也会出现在「我的 → 我的收藏」中。';
      if(nm==='批量处理'&&p) p.textContent='批量页可一次多选图片，逐张混淆或还原；完成后可逐张下载保存（浏览器可能提示允许下载多个文件）。';
    });
    const lastTip=helpWrap.querySelector('.tip');
    if(lastTip) lastTip.textContent='网页版基于浏览器本地能力运行；如遇到问题请刷新页面或更换 Chrome / Edge / Safari 等现代浏览器。';
  }
  // PWA：离线缓存
  if('serviceWorker' in navigator){
    window.addEventListener('load',()=>{ navigator.serviceWorker.register('./sw.js').catch(()=>{}); });
  }
})();
</script>
</body>'''
html = html.replace('</body>', web_js, 1)

os.makedirs(os.path.dirname(DST), exist_ok=True)
open(DST, 'w', encoding='utf-8').write(html)
print('web/index.html built:', len(html), 'bytes')
# GitHub Pages 镜像目录：与 web/ 同步（仓库设置 Pages 源为 main 分支 /docs）
import shutil
DOCS = os.path.join(ROOT, 'docs')
os.makedirs(DOCS, exist_ok=True)
for f in ['index.html', 'manifest.webmanifest', 'sw.js', 'icon.svg', '_headers']:
    src = os.path.join(ROOT, 'web', f)
    if os.path.exists(src):
        shutil.copyfile(src, os.path.join(DOCS, f))
print('docs/ synced for GitHub Pages')
