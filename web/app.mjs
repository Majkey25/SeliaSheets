import "./icons.mjs";
import {PAGE_WIDTH,PAGE_HEIGHT,createBook,createPage,createLibrary,makeBackup,makeNotebookBackup,readBackup,appendBackup,drawStroke,compactInk,backupBudget,importBudget,encodedSize} from "./model.mjs";
import {loadEraser,startEraser} from "./eraser.mjs";
let eraserKernel;
loadEraser().then(kernel=>{eraserKernel=kernel;});
const $=id=>document.getElementById(id);
const DB="SeliaSheets-web";
let importing=false;
const canvas=$("canvas"),ctx=canvas.getContext("2d");
let db, library, bookId, pageId, mode="ink", live, drawFrame, saveTimer, saving=false,dirty=false, revision=0, storageBlocked=false;
let storageWarning;
function status(message,error=false){
  if(storageBlocked){
    if(!error)return;
    message=storageWarning+" "+message;
  }
  $("status").textContent=message;
  $("status").classList.toggle("error",error);
}
const activeBook=()=>library.books.find(b=>b.id===bookId)??library.books[0];
const activePage=()=>activeBook().pages.find(p=>p.id===pageId)??activeBook().pages[0];
let budget;
function reserve(bytes,points=0){
  if(budget(bytes,points))return true;
  status("Backup limit reached. Export a copy and free space before adding more.",true);
  return false;
}
function accountInk(strokes,adding){
  let samples=0,bytes=0,count=0;
  for(const stroke of strokes){
    samples+=stroke.points.length;
    bytes+=encodedSize(stroke)+1;
    count++;
  }
  // The first item in an array has no preceding comma.
  if(activePage().strokes.length===(adding?0:count))bytes--;
  return adding?reserve(bytes,samples):reserve(-bytes,-samples);
}
const narrow=matchMedia("(max-width:930px)");
const body=document.body;
function toggleLibrary(open){
  body.classList.toggle("libraryOpen",open && narrow.matches);
  body.classList.toggle("railClosed",!open && !narrow.matches);
  $("libraryToggle").setAttribute("aria-expanded",open);
}
function focusMode(value){
  body.classList.toggle("focus",value);
  $("focus").setAttribute("aria-pressed",value);
  toggleLibrary(!value && !narrow.matches);
}
narrow.addEventListener("change",()=>focusMode(false));
toggleLibrary(!narrow.matches);
$("libraryToggle").onclick=()=>{
  const open=$("libraryToggle").getAttribute("aria-expanded")!=="true";
  focusMode(false);
  toggleLibrary(open);
};
document.querySelector(".editor").onclick=()=>{if(narrow.matches)toggleLibrary(false)};
$("focus").onclick=()=>focusMode(!body.classList.contains("focus"));
for(const btn of document.querySelectorAll("[data-close]")) btn.onclick=()=>btn.closest("dialog").close();
for (const [id,dialog] of [["files","fileDialog"],["settings","preferences"],["width","sizeDialog"]]) {
  $(id).onclick=()=>{if(library){finishInk(); $(dialog).showModal();}};
}
$("create").onclick=()=>{
  $("newBook").hidden=!$("newBook").hidden;
  if(!$("newBook").hidden)$("bookName").focus();
};
const prefKey="SeliaSheets-web-workspace";
let prefs={};
try {
  const saved=JSON.parse(localStorage.getItem(prefKey));
  if(saved && typeof saved==="object" && !Array.isArray(saved))prefs=saved;
} catch {}
for(const name of ["pen","marker"]){
  if(![.5,1,2].includes(prefs[name+"Width"]))delete prefs[name+"Width"];
  if(!/^#[a-f0-9]{6}$/i.test(prefs[name+"Color"]))delete prefs[name+"Color"];
}
function remember(){
  try{localStorage.setItem(prefKey,JSON.stringify(prefs));}catch{}
}
function applyPrefs(){
  for(const name of ["finger","guides","quick","binding"]) $(name).checked=prefs[name]!==false;
  body.classList.toggle("noGuides",!$("guides").checked);
  body.classList.toggle("unbound",!$("binding").checked);
  body.classList.toggle("penOnly",!$("finger").checked);
  $("palette").hidden=!$("quick").checked;
  $("zoom").value=["125","150","200"].includes(prefs.zoom)?prefs.zoom:"100";
  document.querySelector(".scrollPaper").style.setProperty("--zoom",$("zoom").value+"%");
}
$("zoom").onchange=()=>{
  prefs.zoom=$("zoom").value;applyPrefs();remember();
  document.querySelector(".scrollPaper").scrollLeft=0;
};
for(const name of ["finger","guides","quick","binding"]) $(name).onchange=()=>{
  prefs[name]=$(name).checked;applyPrefs();remember();
};
applyPrefs();
function openDB(){
  return new Promise((resolve,reject)=>{
    const req=indexedDB.open(DB,1);
    req.onupgradeneeded=()=>req.result.createObjectStore("library");
    req.onsuccess=()=>resolve(req.result);
    req.onerror=()=>reject(req.error);req.onblocked=()=>reject(new Error("Close other PenJot tabs and reload."));
  });
}
function readLocal(){
  return new Promise((resolve,reject)=>{
    const req=db.transaction("library").objectStore("library").get("current");
    req.onsuccess=()=>resolve(req.result);req.onerror=()=>reject(req.error);
  });
}
class StaleRevision extends Error {}
function writeLocal(snapshot,writeId){
  return new Promise((resolve,reject)=>{
    const tx=db.transaction("library","readwrite"),store=tx.objectStore("library");
    const req=store.get("current");
    let conflict=false;
    req.onsuccess=()=>{
      // The first transaction may have committed just before the connection closed.
      if(req.result?.writeId===writeId && req.result.revision===revision+1)return;
      if((req.result?.revision??0)!==revision){conflict=true;tx.abort();return;}
      store.put({revision:revision+1,writeId,library:snapshot},"current");
    };
    tx.oncomplete=()=>{revision++;resolve();};
    tx.onabort=()=>reject(conflict
      ? new StaleRevision("Another tab changed the library. Export this tab's notes before reloading.")
      : new Error("Could not save. Export a backup before closing."));
  });
}
async function save(){
  clearTimeout(saveTimer);saveTimer=undefined;
  if(storageBlocked)return;
  dirty=true;
  if(saving)return;
  saving=true;
  try {
    // IndexedDB snapshots the value at put(). Edits during an active write need just one follow-up.
    while(dirty){
      dirty=false;
      const writeId=crypto.randomUUID();
      try{
        await writeLocal(library,writeId);
      }catch(error){
        if(error instanceof StaleRevision)throw error;
        // A suspended mobile tab can lose its connection. Retry once, still checking the revision.
        db.close();
        db=await openDB();
        await writeLocal(library,writeId);
      }
    }
    if(!saveTimer)status("Saved locally");
  } catch(e) {
    storageWarning=e instanceof StaleRevision?e.message:"Could not save. Export a backup before closing.";
    status(storageWarning,true);
    storageBlocked=true;
    $("workspace").inert=true;
    for(const id of ["renameBook","remove","restore"])$(id).disabled=true;
  } finally { saving=false; }
}
function changed(defer=false){
  if(storageBlocked)return;
  status("Saving…");
  if(!defer){save();return;}
  clearTimeout(saveTimer);saveTimer=setTimeout(save,100);
}
function pick(book,page){
  finishInk();
  bookId=book.id;pageId=(page??book.pages[0]).id;
  prefs.page=pageId;remember();
  if(narrow.matches)toggleLibrary(false);
  render();window.scrollTo(0,0);
  document.querySelector(".scrollPaper").scrollLeft=0;
}
function renderNav(container,items,selected,action){
  const el=$(container);el.replaceChildren(...items.map((item,index)=>{
    const button=document.createElement("button");button.textContent=item.title||"Untitled page";
    button.dataset.page=item.number??index+1;
    if(item.id===selected)button.setAttribute("aria-current","true");
    button.addEventListener("click",()=>action(item));return button;
  }));
}
let lastSearch;
function search(textOnly=false){
  const q=$("find").value.trim().toLocaleLowerCase();
  $("results").hidden=!q;$("catalog").hidden=!!q;
  if(!q){lastSearch=undefined;return;}
  const matches=(book,page)=>[book.title,page.title,page.text].some(t=>t.toLocaleLowerCase().includes(q));
  const selected=activePage();
  if(textOnly && lastSearch?.q===q && lastSearch.current.page===selected){
    const {hits,current,at}=lastSearch;
    const found=matches(current.book,selected),listed=hits[at]===current;
    if(found===listed)return;
    if(found)hits.splice(at,0,current);else hits.splice(at,1);
  }else{
    const hits=[];
    for(const book of library.books){
      for(const [index,page] of book.pages.entries()){
        const found=matches(book,page);
        if(!found && page!==selected)continue;
        const hit={book,page,id:page.id,number:index+1,title:book.title+"\n"+(page.title||"Untitled page")};
        // Only a text edit can reuse this position. Navigation and structural changes run a full search.
        if(page===selected)lastSearch={q,hits,current:hit,at:hits.length};
        if(found)hits.push(hit);
      }
    }
  }
  const {hits}=lastSearch;
  renderNav("results",hits,selected.id,hit=>pick(hit.book,hit.page));
  if(!hits.length)$("results").textContent="No matching notes";
}
$("find").oninput=()=>search();
function paint(){
  ctx.clearRect(0,0,PAGE_WIDTH,PAGE_HEIGHT);
  for(const s of activePage().strokes)drawStroke(ctx,s);
}
function render(){
  const b=activeBook(),p=activePage();
  renderNav("books",library.books,b.id,item=>pick(item));renderNav("pages",b.pages,p.id,item=>pick(b,item));
  $("pageUp").disabled=b.pages[0]===p;$("pageDown").disabled=b.pages.at(-1)===p;
  $("bookTitle").textContent=b.title;$("pageTitle").value=p.title;$("pageText").value=p.text;
  $("backupName").textContent=b.title;
  $("backup").hidden=library.books.length<2;
  $("sheet").className="sheet "+p.pattern;$("pattern").value=p.pattern;
  const background=$("pdfBackground");background.hidden=!p.pdfImage;
  if(p.pdfImage)background.src=p.pdfImage;else background.removeAttribute("src");
  $("sheet").classList.toggle("hasPdf",!!p.pdfImage);
  $("back").disabled=$("pageUp").disabled;$("next").disabled=$("pageDown").disabled;
  $("position").textContent=(b.pages.indexOf(p)+1)+" / "+b.pages.length;
  $("remove").disabled=storageBlocked||importing;
  search();historyControls();paint();
}
const tools=["ink","marker","line","erase","type","pan"];
const preview=$("live").getContext("2d");
const preset=()=>mode==="marker"?"marker":"pen";
function palette(){
  const color=prefs[preset()+"Color"]??(mode==="marker"?"#ffbf24":"#172e39");
  $("color").value=color;
  let custom=true;
  for(const button of document.querySelectorAll("[data-color]")){
    const match=button.dataset.color===color;
    button.style.setProperty("--swatch",button.dataset.color);
    button.setAttribute("aria-pressed",match);
    if(match)custom=false;
  }
  const label=$("color").parentElement;
  label.classList.toggle("active",custom);
  label.style.setProperty("--swatch",custom?color:"");
  const width=prefs[preset()+"Width"]??1;
  $("width").style.setProperty("--size",4+width*5+"px");
  for(const button of document.querySelectorAll("[data-width]")){
    button.setAttribute("aria-pressed",Number(button.dataset.width)===width);
  }
}
function setMode(next){
  finishInk();mode=next;
  $("sheet").dataset.mode=next;
  $("pageText").readOnly=next!=="type";
  if(next!=="type")$("pageText").scrollTop=0;
  for(const tool of tools) $(tool).setAttribute("aria-pressed",tool===next);
  palette();
  if(next==="type")$("pageText").focus();
}
for(const tool of tools)$(tool).onclick=()=>setMode(tool);
function colorChange(value){
  if(!["ink","line","marker"].includes(mode))setMode("ink");
  prefs[preset()+"Color"]=value;
  palette();remember();
}
for(const button of document.querySelectorAll("[data-color]"))button.onclick=()=>colorChange(button.dataset.color);
$("color").oninput=e=>colorChange(e.target.value);
for(const button of document.querySelectorAll("[data-width]"))button.onclick=()=>{
  prefs[preset()+"Width"]=Number(button.dataset.width);
  palette();remember();$("sizeDialog").close();
};
const histories=new WeakMap();
function historyFor(page){
  if(!histories.has(page))histories.set(page,{undo:[],redo:[]});
  return histories.get(page);
}
function historyControls(){
  const p=activePage(),h=historyFor(p);
  $("undo").disabled=!h.undo.length&&!p.strokes.length;
  $("redo").disabled=!h.redo.length;
}
function record(edit){
  const h=historyFor(activePage());
  h.undo.push(edit);h.redo.length=0;
  if(h.undo.length>60)h.undo.shift();
  historyControls();changed();
}
function undo(redo=false){
  finishInk();
  const page=activePage(),h=historyFor(page);
  const stack=redo?h.redo:h.undo;
  if(!stack.length && !redo && page.strokes.length)stack.push({add:page.strokes.at(-1)});
  if(!stack.length)return;
  const edit=stack.at(-1);
  if(!accountInk(edit.add?[edit.add]:edit.removed.values(),edit.add?redo:!redo))return;
  stack.pop();
  if(edit.add){
    if(redo)page.strokes.push(edit.add);else page.strokes.pop();
  } else if(redo) {
    page.strokes=page.strokes.filter((s,i)=>!edit.removed.has(i));
  } else {
    for(const [index,stroke] of edit.removed)page.strokes.splice(index,0,stroke);
  }
  (redo?h.undo:h.redo).push(edit);
  paint();historyControls();changed();
}
$("undo").onclick=()=>undo();
$("redo").onclick=()=>undo(true);
function point(e){
  const r=canvas.getBoundingClientRect();
  const c=(n,max)=>Math.round(Math.max(0,Math.min(max,n))*10)/10;
  return [c((e.clientX-r.left)*PAGE_WIDTH/r.width,PAGE_WIDTH),c((e.clientY-r.top)*PAGE_HEIGHT/r.height,PAGE_HEIGHT),e.pointerType==="pen"&&e.pressure>0?Math.round(e.pressure*100)/100:.55];
}
function paintLive(){
  drawFrame=undefined;
  preview.clearRect(0,0,PAGE_WIDTH,PAGE_HEIGHT);
  if(live?.stroke)drawStroke(preview,live.stroke);
}
function eraseTo(to){
  const page=activePage();
  const had=live.removed.size;
  live.eraser.step(live.last,to);
  live.last=to;
  if(live.removed.size!==had && !drawFrame){
    // Coalesced samples need exact hit tests but only one preview per frame.
    drawFrame=requestAnimationFrame(()=>{
      drawFrame=undefined;
      ctx.clearRect(0,0,PAGE_WIDTH,PAGE_HEIGHT);
      page.strokes.forEach((s,i)=>{if(!live.removed.has(i))drawStroke(ctx,s);});
    });
  }
}
function finishInk(cancel=false){
  if(!live)return;
  const p=activePage(), {stroke,removed}=live;
  live.eraser?.close();
  const pendingErase=removed && drawFrame;
  live=undefined;
  cancelAnimationFrame(drawFrame);paintLive();
  if(cancel){if(removed)paint();return;}
  if(stroke){
    stroke.points=compactInk(stroke.points);
    if(!accountInk([stroke],true))return;
    p.strokes.push(stroke);
    drawStroke(ctx,stroke);
    record({add:stroke});
  }else if(removed.size){
    const changes=new Map();
    const remaining=p.strokes.filter((s,i)=>{
      if(!removed.has(i))return true;
      changes.set(i,s);return false;
    });
    accountInk(changes.values(),false);
    p.strokes=remaining;
    if(pendingErase)paint();
    record({removed:changes});
  }
}
// Keep a multi-touch gesture cancelled even if a finger lifts and lands again.
const touches=new Set();
window.addEventListener("pointerdown",e=>{
  if(e.pointerType!=="touch")return;
  touches.add(e.pointerId);
  if(touches.size>1 && live?.touch)finishInk(true);
},true);
for(const name of ["pointerup","pointercancel"]){
  window.addEventListener(name,e=>touches.delete(e.pointerId),true);
}
window.addEventListener("blur",()=>{touches.clear();finishInk();});
canvas.addEventListener("pointerdown",e=>{
  if(mode==="type"||mode==="pan"||e.button!==0)return;
  if(e.pointerType==="touch"&&(!$("finger").checked||touches.size!==1))return;
  if(live && live.touch && e.pointerType==="pen")finishInk(true);
  if(live)return;
  if(mode!=="erase" && activePage().strokes.length>=10000){status("Ink limit reached on this page.",true);return;}
  const start=point(e);
  canvas.setPointerCapture(e.pointerId);
  live={id:e.pointerId,touch:e.pointerType==="touch"};
  if(mode==="erase"){
    live.eraser=startEraser(eraserKernel,activePage().strokes);
    live.removed=live.eraser.removed;live.last=start;eraseTo(start);
  }else{
    live.stroke={color:$("color").value,points:[start],scale:prefs[preset()+"Width"]??1};
    if(mode==="marker")live.stroke.marker=true;
    paintLive();
  }
});
function addPoint(e){
  const q=point(e);
  if(live.removed){eraseTo(q);return;}
  const points=live.stroke.points,prev=points.at(-1);
  if(prev[0]===q[0]&&prev[1]===q[1])return;
  if(mode==="line")points[1]=q;
  else if(points.length<6000)points.push(q);
}
canvas.addEventListener("pointermove",e=>{
  if(live?.id!==e.pointerId)return;
  const samples=e.getCoalescedEvents?.();
  if(samples?.length)for(const sample of samples)addPoint(sample);
  else addPoint(e);
  if(!drawFrame && live.stroke)drawFrame=requestAnimationFrame(paintLive);
});
canvas.addEventListener("pointerup",e=>{if(live?.id===e.pointerId){addPoint(e);finishInk();}});
canvas.addEventListener("pointercancel",e=>{if(live?.id===e.pointerId)finishInk(true);});
canvas.addEventListener("lostpointercapture",e=>{if(live?.id===e.pointerId)finishInk();});
function updateField(input,key){
  const page=activePage();
  if(!reserve(encodedSize(input.value)-encodedSize(page[key]))){input.value=page[key];return false;}
  page[key]=input.value;
  changed(true);
  return true;
}
$("pattern").onchange=e=>{if(updateField(e.target,"pattern"))render();};
$("pageTitle").oninput=e=>{
  if(!updateField(e.target,"title"))return;
  renderNav("pages",activeBook().pages,activePage().id,p=>pick(activeBook(),p));search();
};
$("pageText").maxLength=150000;
$("pageText").oninput=e=>{if(updateField(e.target,"text")&&$("find").value)search(true);};
$("newBook").onsubmit=e=>{
  e.preventDefault();const title=$("bookName").value.trim();
  if(!title)return;
  if(library.books.length>=200){status("Notebook limit reached.");return;}
  const b=createBook(title);
  if(!reserve(encodedSize(b)+1))return;
  library.books.push(b);$("bookName").value="";$("newBook").hidden=true;pick(b);changed();
};
$("renameBook").onclick=()=>{
  const b=activeBook(), value=window.prompt("Notebook name",b.title);
  if(!value?.trim())return;
  const title=value.trim().slice(0,100);
  if(!reserve(encodedSize(title)-encodedSize(b.title)))return;
  b.title=title;changed();render();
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
  const p=createPage("Page "+(b.pages.length+1));
  if(!reserve(encodedSize(p)+1))return;
  b.pages.push(p);pick(b,p);changed();
};
$("append").onclick=()=>$("newPage").click();
function turn(delta){
  const b=activeBook(),next=b.pages[b.pages.indexOf(activePage())+delta];
  if(next)pick(b,next);
}
$("back").onclick=()=>turn(-1);
$("next").onclick=()=>turn(1);
$("remove").onclick=()=>{
  if(importing||storageBlocked)return;
  $("fileDialog").close();
  $("confirmDelete").dataset.bookId=activeBook().id;
  $("deleteText").textContent="All pages in “"+activeBook().title+"” will be removed from this browser. You cannot undo this.";
  $("confirmDelete").showModal();
};
$("confirm").onclick=()=>{
  if(importing||storageBlocked)return;
  finishInk();
  const target=$("confirmDelete").dataset.bookId;
  library.books=library.books.filter(b=>b.id!==target);
  if(!library.books.length)library=createLibrary();
  budget=backupBudget(library);
  $("confirmDelete").close();pick(library.books[0]);changed();
};
document.addEventListener("keydown",e=>{
  if(!library||storageBlocked||document.querySelector("dialog[open]")||e.target.matches("input,textarea,select"))return;
  if(e.key==="Escape"){focusMode(false);return;}
  if((e.ctrlKey||e.metaKey)&&e.key.toLowerCase()==="z"){e.preventDefault();undo(e.shiftKey);return;}
  if(e.ctrlKey||e.metaKey||e.altKey)return;
  if(e.key==="PageUp"||e.key==="PageDown"){e.preventDefault();turn(e.key==="PageUp"?-1:1);}
});
function download(blob,name){
  const url=URL.createObjectURL(blob),a=document.createElement("a");a.href=url;a.download=name;a.click();setTimeout(()=>URL.revokeObjectURL(url),60000);
}
$("backupBook").onclick=()=>{
  $("fileDialog").close();
  try{download(makeNotebookBackup(library,bookId),"penjot-notebook.json");}
  catch(e){status(e.message,true);}
};
$("backup").onclick=()=>{
  $("backupTitle").textContent="Back up all "+library.books.length+" notebooks?";
  $("confirmBackup").showModal();
};
$("downloadAll").onclick=()=>{
  $("confirmBackup").close();
  $("fileDialog").close();
  try{download(makeBackup(library),"penjot-web-backup.json");}
  catch(e){status(e.message,true);}
};
function setImporting(value){
  importing=value;
  $("files").disabled=value;
  $("selectPdf").disabled=value;
  $("remove").disabled=value||storageBlocked;
  $("restore").disabled=value||storageBlocked;
}
$("selectPdf").onclick=()=>$("pdfFile").click();
$("pdfFile").onchange=async event=>{
  const file=event.target.files[0], book=activeBook();event.target.value="";
  if(!file||importing||storageBlocked)return;
  setImporting(true);
  try{
    status("Opening PDF locally…");
    const {importPdf}=await import("./pdf-import.mjs");
    const pages=await importPdf(file,(count,total)=>status("Importing PDF page "+count+" of "+total+"…"));
    if(storageBlocked)return;
    if(book.pages.length+pages.length>300)throw new Error("This notebook already has too many pages.");
    finishInk();
    const original=book.pages.length;book.pages.push(...pages);
    try{budget=importBudget(library);}catch(e){book.pages.splice(original);throw e;}
    pick(book,pages[0]);changed();
  }catch(e){status(e.message || "Could not import PDF.",true);}
  finally{setImporting(false);}
};
$("restore").onclick=()=>{$("fileDialog").close();$("backupFile").click();};
$("backupFile").onchange=async e=>{
  const file=e.target.files[0];e.target.value="";
  if(!file||importing||$("confirmDelete").open)return;
  setImporting(true);
  try{
    if(storageBlocked)throw new Error("Cannot import while saving is unavailable.");
    const imported=await readBackup(file);
    if(storageBlocked)throw new Error("Cannot import while saving is unavailable.");
    finishInk();
    const merged=appendBackup(library,imported);
    library=merged.library;budget=merged.budget;pick(library.books.at(-1));changed();
  }catch(e){status(e.message,true);}
  finally{setImporting(false);}
};
function buildPrintPages(area,copy){
  for(const p of activeBook().pages){
    const wrapper=document.createElement("article"),h=document.createElement("h2"),sheet=document.createElement("div"),t=document.createElement("div");
    wrapper.className="printPage";h.textContent=p.title||"Untitled page";sheet.className="sheet "+p.pattern;t.className="printedText";t.textContent=p.text;
    if(p.pdfImage){const image=document.createElement("img");image.src=p.pdfImage;image.alt="Imported PDF page";sheet.classList.add("hasPdf");sheet.append(image);}
    sheet.append(t);
    if(p.strokes.length){
      // Reuse a single drawing surface instead of retaining one full canvas per page.
      const ink=document.createElement("img"),pen=copy.getContext("2d");
      pen.clearRect(0,0,PAGE_WIDTH,PAGE_HEIGHT);
      for(const stroke of p.strokes)drawStroke(pen,stroke);
      ink.alt="Handwriting";ink.src=copy.toDataURL();ink.className="printedInk";
      sheet.append(ink);
    }
    wrapper.append(h,sheet);area.append(wrapper);
    if(p.text && (t.scrollHeight>t.clientHeight || t.scrollWidth>t.clientWidth || !t.clientHeight)){
      const continuation=document.createElement("article"), heading=document.createElement("h2"), body=document.createElement("p");
      continuation.className="printPage";heading.textContent=(p.title||"Untitled page")+" — complete text";body.className="transcript";body.textContent=p.text;continuation.append(heading,body);area.append(continuation);
    }
  }
}
function clearPrint(){
  $("printArea").hidden=true;$("printArea").replaceChildren();
}
$("print").onclick=async()=>{
  finishInk();
  $("fileDialog").close();
  const area=$("printArea"),copy=document.createElement("canvas");
  clearPrint();area.hidden=false;$("print").disabled=true;
  try{
    copy.width=PAGE_WIDTH;copy.height=PAGE_HEIGHT;
    buildPrintPages(area,copy);
    copy.width=copy.height=0;
    for(const image of area.querySelectorAll("img")){
      try{await image.decode();}
      catch{
        const title=image.closest("article").querySelector("h2").textContent;
        clearPrint();status("Could not print “"+title+"”. Check the page image and try again.",true);
        return;
      }
    }
    window.print();
  }catch{
    clearPrint();status("Could not prepare every page. Try again before printing.",true);
  }finally{
    copy.width=copy.height=0;$("print").disabled=false;
  }
};
window.addEventListener("afterprint",clearPrint);
document.addEventListener("visibilitychange",()=>{if(document.hidden){touches.clear();finishInk();if(saveTimer)save();}});
try{
  db=await openDB();const existing=await readLocal();
  if(existing){library=existing.library;revision=existing.revision;}else library=createLibrary();
  budget=backupBudget(library);
  const book=library.books.find(b=>b.pages.some(p=>p.id===prefs.page))??library.books[0];
  pick(book,book.pages.find(p=>p.id===prefs.page));
  setMode("ink");$("workspace").hidden=false;status("Saved locally");
  if(!existing)save();
}catch(e){status("Local storage unavailable. "+e.message,true);}
if("serviceWorker" in navigator)navigator.serviceWorker.register("./sw.js").catch(()=>console.warn("Offline app cache could not be installed."));
