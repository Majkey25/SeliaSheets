import {getDocument, GlobalWorkerOptions} from "./vendor/pdf.mjs";
import {createPage,PAGE_WIDTH,PAGE_HEIGHT} from "./model.mjs";

GlobalWorkerOptions.workerSrc = new URL("./vendor/pdf.worker.mjs",import.meta.url).href;
const MAX_PDF_BYTES=15*1024*1024, MAX_PAGES=24;
export async function importPdf(file, progress=()=>{}) {
  if(!file.size||file.size>MAX_PDF_BYTES)throw new Error("Choose a PDF under 15 MB.");
  const data=new Uint8Array(await file.arrayBuffer());
  if(!new TextDecoder().decode(data.subarray(0,1024)).includes("%PDF-"))throw new Error("This file is not a PDF.");
  const task=getDocument({data,isEvalSupported:false,enableXfa:false,useWasm:false,useSystemFonts:true,maxImageSize:16000000});
  task.onPassword=()=>{task.destroy().catch(()=>{});};
  try{
    const doc=await task.promise;
    if(doc.numPages>MAX_PAGES)throw new Error("Import up to 24 pages at once.");
    const pages=[];
    for(let n=1;n<=doc.numPages;n++){
      progress(n,doc.numPages);
      const pdfPage=await doc.getPage(n), original=pdfPage.getViewport({scale:1}),viewport=pdfPage.getViewport({scale:Math.min(PAGE_WIDTH/original.width,PAGE_HEIGHT/original.height)});
      const canvas=document.createElement("canvas");
      canvas.width=Math.ceil(viewport.width);canvas.height=Math.ceil(viewport.height);
      try{
        await pdfPage.render({canvas,canvasContext:canvas.getContext("2d"),viewport,background:"#ffffff"}).promise;
        const item=createPage(file.name.replace(/\.pdf$/i,"").slice(0,85)+" · "+n);
        item.pattern="plain";item.pdfImage=canvas.toDataURL("image/jpeg",.78);
        if(item.pdfImage.length>700000)item.pdfImage=canvas.toDataURL("image/jpeg",.5);
        if(item.pdfImage.length>700000)throw new Error("A PDF page was too large to store.");
        pages.push(item);
      }finally{canvas.width=canvas.height=0;pdfPage.cleanup();}
    }
    return pages;
  }catch(e){
    if(e?.name==="PasswordException"||e?.name==="AbortException")throw new Error("Password-protected PDFs are not supported.");
    throw e;
  }finally{await task.destroy().catch(()=>{});}
}
