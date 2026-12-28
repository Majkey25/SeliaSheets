import test from "node:test";
import assert from "node:assert/strict";
import {createBook,createLibrary,createPage,validate,makeBackup,makeNotebookBackup,readBackup,appendBackup,drawStroke,compactInk,intersectsStroke,backupBudget,importBudget,encodedSize,MAX_POINTS,MAX_BACKUP_BYTES} from "./model.mjs";

test("ink compaction retains taps, pressure transitions, corners and reversals",()=>{
  const points=[[0,0,.4],[1,0,.5],[2,0,.4],[1,0,.4],[1,2,.4]];
  for(const sample of [points,points.slice(0,1),points.slice(0,2)])assert.deepEqual(compactInk(sample),sample);
  const trace=Array.from({length:2400},(_,i)=>[i/3,120+30*Math.sin(i/50),.55]);
  const result=compactInk(trace);
  assert.ok(result.length<trace.length/4);
  assert.equal(result[0],trace[0]);
  assert.equal(result.at(-1),trace.at(-1));
  let i=1;
  for(const [x,y] of trace){
    while(result[i][0]<x)i++;
    const [a,b]=result[i-1],[c,d]=result[i];
    assert.ok(Math.abs((x-a)*(d-b)-(y-b)*(c-a))/Math.hypot(c-a,d-b)<=.100001);
  }
});

test("an editable copy includes only the selected book, even when titles match",async()=>{
  const library=createLibrary(),first=library.books[0],second=createBook(first.title);
  first.pages[0].text="Other notebook";
  second.pages[0].text="Class notes";
  second.pages[0].strokes.push({color:"#123456",points:[[5,9,.5]]});
  second.pages.push({...createPage("Diagram"),pdfImage:"data:image/jpeg;base64,AA=="});
  library.books.push(second);
  const copy=await readBackup(makeNotebookBackup(library,second.id));
  assert.deepEqual(copy.books,[second]);
  const {library:restored}=appendBackup(library,copy);
  assert.equal(restored.books.length,3);
  assert.notEqual(restored.books.at(-1).id,second.id);
  assert.equal(library.books.length,2);
  assert.deepEqual(await readBackup(makeBackup(library)),library);
});

test("an absent selection cannot default to a different notebook or the entire library",()=>{
  for(const id of [undefined,null,"","removed-id"]){
    assert.throws(()=>makeNotebookBackup(createLibrary(),id),/Select a notebook/);
  }
});

test("the last valid backup survives a failed addition and erasing releases capacity",()=>{
  const library=createLibrary(),reserve=backupBudget(library);
  const room=MAX_BACKUP_BYTES-encodedSize(library);
  assert.ok(reserve(room,MAX_POINTS));
  assert.ok(!reserve(0,1));
  assert.ok(!reserve(1));
  assert.ok(reserve(-12,-1));
  assert.ok(!reserve(12,2));
  assert.ok(reserve(12,1));
  assert.equal(encodedSize("ø"),4);
});

test("import budgets measure the library once and include existing Unicode, PDF and ink",t=>{
  const base=createLibrary(), imported=createLibrary();
  base.books[0].pages[0].text="Příloha ✏️";
  const page=imported.books[0].pages[0];
  page.pdfImage="data:image/jpeg;base64,/9j/AA==";
  page.strokes.push({color:"#123456",points:[[5,9,.5],[6,10,.5]]});
  const stringify=JSON.stringify;
  let serializations=0;
  t.mock.method(JSON,"stringify",value=>{
    if(value?.format==="seliasheets-web")serializations++;
    return stringify(value);
  });
  const {library,budget}=appendBackup(base,imported);
  assert.equal(serializations,1);
  const pdfBudget=importBudget(library);
  assert.equal(serializations,2);
  const remaining=MAX_BACKUP_BYTES-makeBackup(library).size;
  for(const reserve of [budget,pdfBudget]){
    assert.ok(reserve(remaining,MAX_POINTS-2));
    assert.ok(!reserve(1));
    assert.ok(!reserve(0,1));
  }
});

test("imports still validate the complete library before accepting edits",()=>{
  const base=createLibrary(), imported=createLibrary();
  base.books[0].pages[0].id=base.books[0].id;
  assert.throws(()=>importBudget(base),/damaged/);
  assert.throws(()=>appendBackup(base,imported),/damaged/);
});

test("wide translucent ink survives backup and rejects unsupported brush values",async()=>{
  const lib=createLibrary(), strokes=lib.books[0].pages[0].strokes;
  const stroke={scale:2,marker:true,color:"#ffbf24",points:[[5,9,.5],[999,1414,1]]};
  strokes.push(stroke);
  assert.deepEqual(await readBackup(makeBackup(lib)),lib);
  stroke.scale=20;assert.throws(()=>validate(lib));
  stroke.scale=1;stroke.marker="true";assert.throws(()=>validate(lib));
});

test("a fast eraser crosses sparse lines, respects marker width and misses nearby ink",()=>{
  const line={points:[[0,100,.5],[100,100,.5]]};
  assert.ok(intersectsStroke(line,[50,25],[50,175],0));
  assert.ok(!intersectsStroke(line,[50,80],[50,85],0));
  assert.ok(intersectsStroke({...line,marker:true},[50,80],[50,85],0));
  assert.ok(!intersectsStroke(line,[115,100],[120,100],10));
  assert.ok(intersectsStroke({points:[[50,75,.5]]},[50,75],[50,75],0));
});

test("one highlight composites once even across pressure changes",()=>{
  const alphas=[];
  const ctx={beginPath(){},moveTo(){},lineTo(){},stroke(){alphas.push(this.globalAlpha)}};
  const points=[[1,1,.25],[2,2,.75],[3,4,.9]];
  drawStroke(ctx,{points,color:"#123abc",marker:true});
  drawStroke(ctx,{points,color:"#123abc"});
  assert.deepEqual(alphas,[.35,1,1]);
});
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
  const {library:a}=appendBackup(base,copy);
  assert.deepEqual(base,copy);assert.equal(a.books.length,2);
  assert.notEqual(a.books[0].id,a.books[1].id);assert.notEqual(a.books[0].pages[0].id,a.books[1].pages[0].id);
});

test("a full archive can replace only an empty starter when it would not fit",async()=>{
  const source=createLibrary();
  source.books=Array.from({length:200},(_,i)=>createBook("Notes "+i));
  source.books.at(-1).pages[0].text="Last page";
  const archive=await readBackup(makeBackup(source));
  const {library:restored,budget}=appendBackup(createLibrary(),archive);
  assert.equal(restored.books.length,200);
  assert.ok(budget(MAX_BACKUP_BYTES-encodedSize(restored)));
  assert.ok(!budget(1));
  assert.equal(restored.books.at(-1).pages[0].text,"Last page");
  assert.notEqual(restored.books[0].id,archive.books[0].id);
  for(const field of [{text:"Notes"},{title:"Updated"},{pattern:"grid"},{pdfImage:"data:image/jpeg;base64,AA=="},{strokes:[{color:"#123456",points:[[5,9,.5]]}]}]){
    const existing=createLibrary();
    Object.assign(existing.books[0].pages[0],field);
    const before=structuredClone(existing);
    assert.throws(()=>appendBackup(existing,archive),/Not enough space/);
    assert.deepEqual(existing,before);
  }
  archive.books.pop();
  assert.equal(appendBackup(createLibrary(),archive).library.books.length,200);
});

test("existing backups and raster PDF pages remain editable across restore", async()=>{
  const before=createLibrary(),p=before.books[0].pages[0];
  assert.equal(before.format,"seliasheets-web");
  assert.equal(before.version,1);
  const old=await readBackup(makeBackup(before));assert.equal(old.books[0].pages[0].pdfImage,undefined);
  p.pdfImage="data:image/jpeg;base64,/9j/AA==";p.text="Annotation";
  assert.deepEqual(await readBackup(makeBackup(before)),before);
  p.pdfImage="data:image/svg+xml;base64,AAAA";
  assert.throws(()=>makeBackup(before));
});
