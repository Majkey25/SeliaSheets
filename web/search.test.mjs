import assert from "node:assert/strict";
import test from "node:test";
import {createBook,createLibrary,createPage} from "./model.mjs";

// Run the editor's input and navigation handlers with an in-memory library.
async function editor(t,library){
  const nodes=new Map();
  function element(){
    return {
      value:"",dataset:{},style:{setProperty(){}},classList:{toggle(){}},
      getContext:()=>({clearRect(){}}),removeAttribute(){},
      setAttribute(key,value){this[key]=String(value);},
      addEventListener(name,fn){this["on"+name]=fn;},
      replaceChildren(...children){this.children=children;this.textContent="";},
    };
  }
  function $(id){
    if(!nodes.has(id))nodes.set(id,element());
    return nodes.get(id);
  }
  function request(result){
    const req={result};
    queueMicrotask(()=>req.onsuccess());
    return req;
  }
  const store={get:()=>request({library,revision:1})};
  const db={transaction:()=>({objectStore:()=>store})};
  const globals={
    indexedDB:{open:()=>request(db)},matchMedia:element,
    localStorage:{getItem(){},setItem(){}},
    document:{body:element(),getElementById:$,querySelector:$,querySelectorAll:()=>[],createElement:element,addEventListener(){}},
    window:{addEventListener(){},scrollTo(){}},
  };
  for(const [key,value] of Object.entries(globals)){
    const original=Object.getOwnPropertyDescriptor(globalThis,key);
    t.after(()=>original?Object.defineProperty(globalThis,key,original):delete globalThis[key]);
    Object.defineProperty(globalThis,key,{value,configurable:true});
  }
  t.mock.method(globalThis,"setTimeout",()=>{});
  await import("./app.mjs");
  return $;
}

test("editing a search hit only rechecks the current page and preserves navigation",async t=>{
  const library=createLibrary(),book=library.books[0];
  const first=book.pages[0];
  first.text="Résumé";
  book.pages.push(createPage(),createPage("RÉSUMÉ"));
  library.books.push(createBook("Résumé"));
  const $=await editor(t,library);
  const results=$("results");
  function type(id,value){
    $(id).value=value;
    $(id).oninput({target:$(id)});
  }
  const rows=()=>results.children.map(b=>[b.dataset.page,b["aria-current"]==="true"]);
  $("next").onclick();
  type("find","  résumé ");
  assert.deepEqual(rows(),[[1,false],[3,false],[1,false]]);
  let reads=0;
  Object.defineProperty(first,"text",{get(){reads++;return "Résumé";}});
  type("pageText","RÉSUMÉ");
  assert.deepEqual(rows(),[[1,false],[2,true],[3,false],[1,false]]);
  assert.equal(reads,0);
  const button=results.children[1];
  type("pageText","résumé!");
  assert.equal(results.children[1],button);
  type("pageText","");
  assert.deepEqual(rows(),[[1,false],[3,false],[1,false]]);
  assert.equal(reads,0);
  type("pageTitle","Résumé");
  type("pageText","Other");
  assert.deepEqual(rows(),[[1,false],[2,true],[3,false],[1,false]]);
  results.children.at(-1).onclick();
  type("pageText","Other");
  assert.deepEqual(rows(),[[1,false],[2,false],[3,false],[1,true]]);
  assert.ok($("back").disabled && $("next").disabled);
  type("find","other");
  type("pageText","");
  assert.deepEqual(rows(),[[2,false]]);
  $("find").value="absent";
  type("pageText","Other");
  assert.equal(results.textContent,"No matching notes");
  type("find"," ");
  type("pageText","Other");
  assert.ok(results.hidden);
  assert.equal($("catalog").hidden,false);
});
