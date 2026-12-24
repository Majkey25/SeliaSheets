import {PAGE_WIDTH,PAGE_HEIGHT,createBook,createPage,createLibrary,makeBackup,readBackup,appendBackup,drawStroke} from "./model.mjs";
const $=id=>document.getElementById(id);
const DB="SeliaSheets-web";
let importing=false;
const canvas=$("canvas"),ctx=canvas.getContext("2d");
let db, library, bookId, pageId, mode="ink", live, drawFrame, saveTimer, queue=Promise.resolve(), revision=0, storageBlocked=false;
const status=message=>{$("status").textContent=message};
const activeBook=()=>library.books.find(b=>b.id===bookId)??library.books[0];
const activePage=()=>activeBook().pages.find(p=>p.id===pageId)??activeBook().pages[0];
$("libraryToggle").onclick=()=>{const expanded=$("libraryToggle").getAttribute("aria-expanded")==="true";$("libraryToggle").setAttribute("aria-expanded",String(!expanded));$("workspace").classList.toggle("libraryOpen",!expanded);};
function openDB(){
  return new Promise((resolve,reject)=>{
    const req=indexedDB.open(DB,1);
    req.onupgradeneeded=()=>req.result.createObjectStore("library");
    req.onsuccess=()=>resolve(req.result);
    req.onerror=()=>reject(req.error);req.onblocked=()=>reject(new Error("Close other SeliaSheets tabs and reload."));
  });
}
function readLocal(){
  return new Promise((resolve,reject)=>{
    const req=db.transaction("library").objectStore("library").get("current");
    req.onsuccess=()=>resolve(req.result);req.onerror=()=>reject(req.error);
  });
}
function writeLocal(snapshot){
  return new Promise((resolve,reject)=>{
    const tx=db.transaction("library","readwrite"),store=tx.objectStore("library");
    const req=store.get("current");
    let conflict=false;
    req.onsuccess=()=>{
      if ((req.result?.revision??0)!==revision){conflict=true;tx.abort();return;}
      store.put({revision:revision+1,library:snapshot},"current");
    };
    tx.oncomplete=()=>{revision++;resolve();};
    tx.onabort=()=>reject(new Error(conflict?"Another tab changed the library. Export this tab's notes before reloading.":"Could not save. Export a backup before closing."));
  });
}
function save(){
  clearTimeout(saveTimer);saveTimer=undefined;
  if(storageBlocked)return;
  const snapshot=structuredClone(library);
  queue=queue.then(async()=>{if(storageBlocked)return;await writeLocal(snapshot);if(!saveTimer)status("Saved on this device");}).catch(e=>{storageBlocked=true;status(e.message);});
}
function changed(defer=false){
  if(storageBlocked)return;
  status("Saving on this device…");
  if(!defer){save();return;}
  clearTimeout(saveTimer);saveTimer=setTimeout(save,100);
}
function pick(book,page){
  finishInk();bookId=book.id;pageId=(page??book.pages[0]).id;render();
}
function renderNav(container,items,selected,action){
  const el=$(container);el.replaceChildren(...items.map(item=>{
    const button=document.createElement("button");button.textContent=item.title||"Untitled page";
    if(item.id===selected)button.setAttribute("aria-current","true");
    button.addEventListener("click",()=>action(item));return button;
  }));
}
function paint(){
  drawFrame=undefined;
  ctx.clearRect(0,0,PAGE_WIDTH,PAGE_HEIGHT);
  for(const s of activePage().strokes)drawStroke(ctx,s);
  if(live)drawStroke(ctx,live);
}
function render(){
  const b=activeBook(),p=activePage();
  renderNav("books",library.books,b.id,item=>pick(item));renderNav("pages",b.pages,p.id,item=>pick(b,item));
  $("pageUp").disabled=b.pages[0]===p;$("pageDown").disabled=b.pages.at(-1)===p;
  $("bookTitle").textContent=b.title;$("pageTitle").value=p.title;$("pageText").value=p.text;
  $("sheet").className="sheet "+p.pattern;$("pattern").value=p.pattern;
  const background=$("pdfBackground");background.hidden=!p.pdfImage;
  if(p.pdfImage)background.src=p.pdfImage;else background.removeAttribute("src");
  $("sheet").classList.toggle("hasPdf",!!p.pdfImage);$("undo").disabled=!p.strokes.length;paint();
}
function setMode(next){
  finishInk();mode=next;$("sheet").dataset.mode=next;$("pageText").readOnly=next==="ink";
  $("ink").setAttribute("aria-pressed",next==="ink");$("type").setAttribute("aria-pressed",next==="text");
  if(next==="text")$("pageText").focus();
}
function point(e){
  const r=canvas.getBoundingClientRect();
  const c=(n,max)=>Math.round(Math.max(0,Math.min(max,n))*10)/10;
  return [c((e.clientX-r.left)*PAGE_WIDTH/r.width,PAGE_WIDTH),c((e.clientY-r.top)*PAGE_HEIGHT/r.height,PAGE_HEIGHT),e.pointerType==="pen"&&e.pressure>0?Math.round(e.pressure*100)/100:.55];
}
function finishInk(){
  if(!live)return;
  const p=activePage();p.strokes.push({color:live.color,points:live.points});live=undefined;
  changed();$("undo").disabled=false;paint();
}
canvas.addEventListener("pointerdown",e=>{
  if(mode!=="ink"||live||e.button!==0||activePage().strokes.length>=10000)return;
  live={id:e.pointerId,color:$("color").value,points:[point(e)]};
  canvas.setPointerCapture(e.pointerId);paint();
});
canvas.addEventListener("pointermove",e=>{
  if(live?.id!==e.pointerId)return;
  if(live.points.length<6000)live.points.push(point(e));
  if(!drawFrame)drawFrame=requestAnimationFrame(paint);
});
canvas.addEventListener("pointerup",e=>{if(live?.id===e.pointerId)finishInk();});
canvas.addEventListener("pointercancel",e=>{if(live?.id===e.pointerId){live=undefined;paint();}});
canvas.addEventListener("lostpointercapture",e=>{if(live?.id===e.pointerId)finishInk();});
$("ink").onclick=()=>setMode("ink");$("type").onclick=()=>setMode("text");
$("undo").onclick=()=>{activePage().strokes.pop();changed();render();};
$("pattern").onchange=e=>{activePage().pattern=e.target.value;changed();render();};
$("pageTitle").oninput=e=>{activePage().title=e.target.value;changed(true);renderNav("pages",activeBook().pages,activePage().id,p=>pick(activeBook(),p));};
$("pageText").maxLength=150000;$("pageText").oninput=e=>{activePage().text=e.target.value;changed(true);};
$("newBook").onsubmit=e=>{
  e.preventDefault();const title=$("bookName").value.trim();
  if(!title)return;
  if(library.books.length>=200){status("Notebook limit reached.");return;}
  const b=createBook(title);library.books.push(b);$("bookName").value="";pick(b);changed();
};
$("renameBook").onclick=()=>{
  const b=activeBook(), value=window.prompt("Notebook name",b.title);
  if(!value?.trim())return;
  b.title=value.trim().slice(0,100);changed();render();
};
function movePage(delta){
  const b=activeBook(),p=activePage(),from=b.pages.indexOf(p),to=from+delta;
  if(to<0||to>=b.pages.length)return;
  [b.pages[from],b.pages[to]]=[b.pages[to],b.pages[from]];
  changed();render();
}
$("pageUp").onclick=()=>movePage(-1);$("pageDown").onclick=()=>movePage(1);
$("newPage").onclick=()=>{
  const b=activeBook();if(b.pages.length>=300){status("Page limit reached in this notebook.");return;}
  const p=createPage("Page "+(b.pages.length+1));b.pages.push(p);pick(b,p);changed();
};
function download(blob,name){
  const url=URL.createObjectURL(blob),a=document.createElement("a");a.href=url;a.download=name;a.click();setTimeout(()=>URL.revokeObjectURL(url),2000);
}
$("backup").onclick=()=>{try{download(makeBackup(library),"seliasheets-web-backup.json");}catch(e){status(e.message);}};
$("selectPdf").onclick=()=>$("pdfFile").click();
$("pdfFile").onchange=async event=>{
  const file=event.target.files[0], book=activeBook();event.target.value="";
  if(!file||importing||storageBlocked)return;
  importing=true;$("selectPdf").disabled=true;
  try{
    status("Opening PDF locally…");
    const {importPdf}=await import("./pdf-import.mjs");
    const pages=await importPdf(file,(count,total)=>status("Importing PDF page "+count+" of "+total+"…"));
    if(book.pages.length+pages.length>300)throw new Error("This notebook already has too many pages.");
    const original=book.pages.length;book.pages.push(...pages);
    try{makeBackup(library);}catch(e){book.pages.splice(original);throw e;}
    pick(book,pages[0]);changed();
  }catch(e){status(e.message || "Could not import PDF.");}
  finally{importing=false;$("selectPdf").disabled=false;}
};
$("restore").onclick=()=>$("backupFile").click();
$("backupFile").onchange=async e=>{
  const file=e.target.files[0];e.target.value="";
  if(!file)return;
  try{
    if(storageBlocked)throw new Error("Cannot import while saving is unavailable.");
    const imported=await readBackup(file);const merged=appendBackup(library,imported);
    library=merged;pick(merged.books.at(-1));changed();
  }catch(e){status(e.message);}
};
$("print").onclick=async()=>{
  finishInk();
  const area=$("printArea");area.replaceChildren();area.hidden=false;
  for(const p of activeBook().pages){
    const wrapper=document.createElement("article"),h=document.createElement("h2"),sheet=document.createElement("div"),copy=document.createElement("canvas"),t=document.createElement("div");
    wrapper.className="printPage";h.textContent=p.title||"Untitled page";sheet.className="sheet "+p.pattern;t.className="printedText";t.textContent=p.text;
    copy.width=PAGE_WIDTH;copy.height=PAGE_HEIGHT;for(const stroke of p.strokes)drawStroke(copy.getContext("2d"),stroke);
    if(p.pdfImage){const image=document.createElement("img");image.src=p.pdfImage;image.alt="Imported PDF page";sheet.classList.add("hasPdf");sheet.append(image);}
    sheet.append(t,copy);wrapper.append(h,sheet);area.append(wrapper);
    if(p.text.length>2200||p.text.split("\n").length>26){
      const continuation=document.createElement("article"), heading=document.createElement("h2"), body=document.createElement("p");
      continuation.className="printPage";heading.textContent=(p.title||"Untitled page")+" — complete text";body.className="transcript";body.textContent=p.text;continuation.append(heading,body);area.append(continuation);
    }
  }
  await Promise.all([...area.querySelectorAll("img")].map(image=>image.decode().catch(()=>{})));
  window.print();
};
window.addEventListener("afterprint",()=>{$("printArea").hidden=true;$("printArea").replaceChildren();});
document.addEventListener("visibilitychange",()=>{if(document.hidden&&saveTimer)save();});
try{
  db=await openDB();const existing=await readLocal();
  if(existing){library=existing.library;revision=existing.revision;}else library=createLibrary();
  pick(library.books[0]);$("workspace").hidden=false;status("Local library");
  if(!existing)save();
}catch(e){status("Local storage unavailable. "+e.message);}
if("serviceWorker" in navigator)navigator.serviceWorker.register("./sw.js").catch(()=>console.warn("Offline app cache could not be installed."));
