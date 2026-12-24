import test from "node:test";
import assert from "node:assert/strict";
import {createLibrary,validate,makeBackup,readBackup,appendBackup} from "./model.mjs";
test("editable ink/text backup round trips",async()=>{
  const base=createLibrary(),page=base.books[0].pages[0];
  Object.assign(page,{text:"Termodynamika",pattern:"grid",strokes:[{color:"#123abc",points:[[5,9,.5],[999,1414,1]]}]});
  assert.deepEqual(await readBackup(makeBackup(base)),base);
});
test("unsupported versions are rejected",()=>{
  assert.throws(()=>validate({...createLibrary(),version:2}));
});
test("out of range ink and duplicate IDs are rejected",()=>{
  const base=createLibrary(),page=base.books[0].pages[0];
  page.strokes=[{color:"#123abc",points:[[1001,90,.5]]}];
  assert.throws(()=>validate(base));page.strokes=[];page.id=base.books[0].id;
  assert.throws(()=>validate(base));
});
test("merge copies notebook and page IDs without mutating either input",()=>{
  const base=createLibrary(),copy=structuredClone(base);
  const a=appendBackup(base,copy);
  assert.deepEqual(base,copy);assert.equal(a.books.length,2);
  assert.notEqual(a.books[0].id,a.books[1].id);assert.notEqual(a.books[0].pages[0].id,a.books[1].pages[0].id);
});

test("existing backups and raster PDF pages remain editable across restore", async()=>{
  const before=createLibrary(),p=before.books[0].pages[0];
  const old=await readBackup(makeBackup(before));assert.equal(old.books[0].pages[0].pdfImage,undefined);
  p.pdfImage="data:image/jpeg;base64,/9j/AA==";p.text="Annotation";
  assert.deepEqual(await readBackup(makeBackup(before)),before);
  p.pdfImage="data:image/svg+xml;base64,AAAA";
  assert.throws(()=>makeBackup(before));
});
