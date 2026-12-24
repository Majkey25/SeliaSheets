export const PAGE_WIDTH = 1000, PAGE_HEIGHT = 1414;
export const MAX_BACKUP_BYTES = 32 * 1024 * 1024;
export const patterns = new Set(["ruled","plain","grid","dot"]);
const uid = () => globalThis.crypto.randomUUID();
export const createPage = (title = "") => ({id:uid(),title,text:"",pattern:"ruled",strokes:[]});
export const createBook = title => ({id:uid(),title,pages:[createPage("Page 1")]});
export const createLibrary = () => ({format:"seliasheets-web", version:1,books:[createBook("My notebook")]});
const fail = () => { throw new Error("Unsupported or damaged SeliaSheets Web backup."); };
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
        total += s.points.length;if(total > 450000) fail();
        return {color:s.color,points:s.points.map(q => {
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
  const merged = validate({...local,books:[...local.books,...copy.books]});
  makeBackup(merged);
  return merged;
}
export function drawStroke(ctx,{color,points}) {
  ctx.strokeStyle=color;ctx.fillStyle=color;ctx.lineCap="round";
  const width = p => 2+5*p;
  if (points.length===1) {
    const [x,y,p]=points[0];ctx.beginPath();ctx.arc(x,y,width(p)/2,0,Math.PI*2);ctx.fill();return;
  }
  for(let i=1;i<points.length;i++){
    const [x1,y1,p1]=points[i-1],[x2,y2,p2]=points[i];ctx.lineWidth=width((p1+p2)/2);
    ctx.beginPath();ctx.moveTo(x1,y1);ctx.lineTo(x2,y2);ctx.stroke();
  }
}
