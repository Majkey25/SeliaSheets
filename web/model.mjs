export const PAGE_WIDTH = 1000, PAGE_HEIGHT = 1414;
export const MAX_BACKUP_BYTES = 32 * 1024 * 1024;
export const MAX_POINTS = 450000;
export const encodedSize = value => new TextEncoder().encode(JSON.stringify(value)).length;

function pointCount(library) {
  let points=0;
  for(const book of library.books)for(const page of book.pages){
    for(const stroke of page.strokes)points+=stroke.points.length;
  }
  return points;
}

// Keep edits exportable without serializing every page on each pointer-up.
export function backupBudget(library) {
  return budgetFor(encodedSize(library),pointCount(library));
}
function budgetFor(bytes,points) {
  return (addedBytes,addedPoints=0)=>{
    if(addedBytes>0 && bytes+addedBytes>MAX_BACKUP_BYTES)return false;
    if(addedPoints>0 && points+addedPoints>MAX_POINTS)return false;
    bytes+=addedBytes;
    points+=addedPoints;
    return true;
  };
}
export const patterns = new Set(["ruled","plain","grid","dot"]);
const uid = () => globalThis.crypto.randomUUID();
export const createPage = (title = "") => ({id:uid(),title,text:"",pattern:"ruled",strokes:[]});
export const createBook = title => ({id:uid(),title,pages:[createPage("Page 1")]});
export const createLibrary = () => ({format:"seliasheets-web", version:1,books:[createBook("My notebook")]});
const fail = () => { throw new Error("Unsupported or damaged PenJot Web backup."); };
const boundedString = (v, max) => typeof v === "string" && v.length <= max;
const real = (v,min,max) => Number.isFinite(v) && v >= min && v <= max;
function validPdfImage(v) {
  if (!boundedString(v,700000) || !/^data:image\/jpeg;base64,[A-Za-z0-9+/]+={0,2}$/.test(v)) fail();
  return v;
}
export function validate(data) {
  if (!data || data.format !== "seliasheets-web" || data.version !== 1 || !Array.isArray(data.books) || !data.books.length || data.books.length > 200) fail();
  let total = 0;
  const ids = new Set();
  function id(value) { if (!boundedString(value,80) || !/^[a-zA-Z0-9-]+$/.test(value) || ids.has(value)) fail(); ids.add(value); return value; }
  const books = data.books.map(b => {
    if (!b || !boundedString(b.title,100) || !Array.isArray(b.pages) || !b.pages.length || b.pages.length > 300) fail();
    return {id:id(b.id),title:b.title,pages:b.pages.map(p => {
      if (!p || !boundedString(p.title,100) || !boundedString(p.text,150000) || !patterns.has(p.pattern) || !Array.isArray(p.strokes) || p.strokes.length > 10000) fail();
      return {id:id(p.id), title:p.title, text:p.text, pattern:p.pattern, ...(p.pdfImage === undefined ? {} : {pdfImage:validPdfImage(p.pdfImage)}), strokes:p.strokes.map(s => {
        if (!s || typeof s.color !== "string" || !/^#[\da-f]{6}$/i.test(s.color) || !Array.isArray(s.points) || !s.points.length || s.points.length > 6000) fail();
        total += s.points.length;if(total > MAX_POINTS) fail();
        if (s.scale !== undefined && ![.5,1,2].includes(s.scale)) fail();
        if (s.marker !== undefined && s.marker !== true) fail();
        return {color:s.color,...(s.scale ? {scale:s.scale}:{}),...(s.marker ? {marker:true}:{}),points:s.points.map(q => {
          if (!Array.isArray(q) || q.length !== 3 || !real(q[0],0,PAGE_WIDTH) || !real(q[1],0,PAGE_HEIGHT) || !real(q[2],0,1)) fail();
          return [q[0],q[1],q[2]];
        })};
      })};
    })};
  });
  return {format:data.format,version:data.version,books};
}
export function makeBackup(data) {
  const blob = new Blob([JSON.stringify(validate(data))],{type:"application/json"});
  if (blob.size > MAX_BACKUP_BYTES) throw new Error("The library is too large for this backup format.");
  return blob;
}
export function importBudget(library) {
  const bytes=encodedSize(validate(library));
  if(bytes>MAX_BACKUP_BYTES)throw new Error("The library is too large for this backup format.");
  return budgetFor(bytes,pointCount(library));
}
export function makeNotebookBackup(library, bookId) {
  const book=library.books.find(item=>item.id===bookId);
  if(!book) throw new Error("Select a notebook to back up.");
  return makeBackup({format:library.format,version:library.version,books:[book]});
}
export async function readBackup(file) {
  if (!file || file.size > MAX_BACKUP_BYTES) throw new Error("Backup exceeds the 32 MB limit.");
  return validate(JSON.parse(await file.text()));
}
export function appendBackup(local, imported) {
  const copy = validate(imported);
  for (const book of copy.books) {
    book.id=uid();
    for (const page of book.pages) page.id=uid();
  }
  const merged = {...local,books:[...local.books,...copy.books]};
  // A fresh installation always has a starter page. Do not count it against a full backup.
  const bytes=merged.books.length>200 ? Infinity : encodedSize(merged);
  if(bytes>MAX_BACKUP_BYTES){
    const [book]=local.books, [page]=book.pages;
    if(local.books.length===1 && book.title==="My notebook" && book.pages.length===1 &&
       page.title==="Page 1" && !page.text && page.pattern==="ruled" && !page.pdfImage && !page.strokes.length){
      return {library:copy,budget:importBudget(copy)};
    }
    throw new Error("Not enough space to add this backup. Export your current notebooks before freeing space.");
  }
  const points=pointCount(merged);
  if(points>MAX_POINTS)throw new Error("The combined notebooks exceed the ink limit. Back up your work before freeing space.");
  // The byte limit was checked above. Keep full validation without building a download.
  validate(merged);
  return {library:merged,budget:budgetFor(bytes,points)};
}
export function drawStroke(ctx,{color,points,scale=1,marker=false}) {
  ctx.strokeStyle=color;
  ctx.fillStyle=color;
  ctx.lineCap="round";
  ctx.lineJoin="round";
  const width = p => scale * (marker ? 30 : 2+5*p);
  if (marker) ctx.globalAlpha=.35;
  try {
    if (points.length===1) {
      const [x,y,p]=points[0];
      ctx.beginPath();ctx.arc(x,y,width(p)/2,0,Math.PI*2);ctx.fill();return;
    }
    // One path avoids darker stripes at each sample of a translucent highlight.
    if (marker || points.every(q => q[2]===points[0][2])) {
      ctx.lineWidth=width(points[0][2]);
      ctx.beginPath();ctx.moveTo(points[0][0],points[0][1]);
      for(let i=1;i<points.length;i++) ctx.lineTo(points[i][0],points[i][1]);
      ctx.stroke();return;
    }
    for(let i=1;i<points.length;i++){
      const [x1,y1,p1]=points[i-1],[x2,y2,p2]=points[i];
      ctx.lineWidth=width((p1+p2)/2);
      ctx.beginPath();ctx.moveTo(x1,y1);ctx.lineTo(x2,y2);ctx.stroke();
    }
  } finally { if (marker) ctx.globalAlpha=1; }
}

// A short window keeps work linear even on long scribbles. Fit against the original
// samples so successive reductions cannot accumulate error or erase a pressure change.
export function compactInk(points) {
  if(points.length<3)return points;
  const kept=[points[0]];
  let start=0;
  for(let end=2;end<points.length;end++){
    const a=points[start], b=points[end];
    let fits=end-start<=32 && a[2]===b[2] && a[2]===points[end-1][2];
    const dx=b[0]-a[0],dy=b[1]-a[1];
    let projection=0;
    for(let i=start+1;fits && i<end;i++){
      const p=points[i],next=(p[0]-a[0])*dx+(p[1]-a[1])*dy;
      fits=next>=projection && next<=dx*dx+dy*dy && distanceSq(p,a,b)<=0.01;
      projection=next;
    }
    if(!fits){start=end-1;kept.push(points[start]);}
  }
  kept.push(points.at(-1));
  return kept;
}

function distanceSq([x,y],[a,b],[c,d]) {
  const dx=c-a,dy=d-b;
  const t=Math.max(0,Math.min(1,((x-a)*dx+(y-b)*dy)/(dx*dx+dy*dy||1)));
  return (x-a-t*dx)**2 + (y-b-t*dy)**2;
}

export function intersectsStroke({points,scale=1,marker},from,to,radius=10) {
  const side=([a,b],[c,d],[x,y])=>(c-a)*(y-b)-(d-b)*(x-a);
  for(let i=0;i<points.length;i++){
    const a=points[Math.max(0,i-1)], b=points[i];
    const reach=radius+scale*(marker?15:1+1.25*(a[2]+b[2]));
    if(Math.max(from[0],to[0])+reach<Math.min(a[0],b[0]) ||
       Math.min(from[0],to[0])-reach>Math.max(a[0],b[0]) ||
       Math.max(from[1],to[1])+reach<Math.min(a[1],b[1]) ||
       Math.min(from[1],to[1])-reach>Math.max(a[1],b[1])) continue;
    if(i===0 && (from[0]-a[0])**2+(from[1]-a[1])**2<=reach**2) return true;
    if(side(a,b,from)*side(a,b,to)<0 && side(from,to,a)*side(from,to,b)<0) return true;
    if(Math.min(distanceSq(from,a,b),distanceSq(to,a,b),distanceSq(a,from,to),distanceSq(b,from,to))<=reach**2) return true;
  }
  return false;
}
