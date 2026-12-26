const icons = {
  panel:"M3 4h18v16H3z M9 4v16 M5.5 8h1 M5.5 12h1",
  pen:"m4 20 3-10 9-5 3 3-5 9z M4 20l5.5-5.5 M16 5l2-2 3 3-2 2 M12 13a1.4 1.4 0 1 1-2.8 0 1.4 1.4 0 1 1 2.8 0",
  rename:"m4 16 12-12 4 4L8 20H4z M14 6l4 4 M14 20h6",
  marker:"m4 17 4-4 3 3-4 4H4z M7 12l9-10 6 6-10 9z M2 22h12",
  line:"m3 16 13-13 5 5L8 21z M13 6l3 3 M10 9l2 2 M7 12l3 3",
  erase:"m3 14 11-11 7 7-11 11H9z M7 10l7 7 M10 21h11",
  text:"M4 8V5h16v3 M12 5v15 M9 20h6",
  hand:"M8 13V5a1.5 1.5 0 1 1 3 0v5-7a1.5 1.5 0 1 1 3 0v7-5a1.5 1.5 0 1 1 3 0v6-3a1.5 1.5 0 1 1 3 0v7a7 7 0 0 1-7 7c-4 0-5-2-7-5l-3-5q1-3 5 1Z",
  undo:"M9 5 3 11l6 6 M3 11h11q7 0 7 8",
  redo:"m15 5 6 6-6 6 M21 11H10q-7 0-7 8",
  expand:"M3 9V3h6 M15 3h6v6 M21 15v6h-6 M9 21H3v-6",
  sliders:"M3 7h3m5 0h10 M3 17h10m5 0h3 M11 7a2.5 2.5 0 1 1-5 0 2.5 2.5 0 1 1 5 0 M18 17a2.5 2.5 0 1 1-5 0 2.5 2.5 0 1 1 5 0",
  export:"M12 15V2 M7 7l5-5 5 5 M4 12v9h16v-9",
  notebook:"M6 3h13v18H6a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2Z M8 3v18 M11 8h5",
  library:"M3 4h4v16H3z M10 4v16 M13 5l4-1 4 15-4 1z",
  file:"M5 3h9l5 5v13H5z M14 3v6h5 M9 15h6 M12 12v6",
  print:"M6 9V3h12v6 M6 18H3V9h18v9h-3 M6 14h12v8H6z",
  search:"M17 10a7 7 0 1 1-14 0 7 7 0 1 1 14 0 M15 15l6 6",
  up:"m6 15 6-6 6 6",down:"m6 9 6 6 6-6",back:"m15 6-6 6 6 6",next:"m9 6 6 6-6 6",
  plus:"M12 5v14 M5 12h14",close:"M5 5l14 14 M19 5 5 19",
  trash:"M4 6h16 M9 6V3h6v3 M6 6l1 15h10l1-15 M10 10v7 M14 10v7"
};
for (const el of document.querySelectorAll("[data-icon]")) {
  const svg=document.createElementNS("http://www.w3.org/2000/svg","svg");
  const path=document.createElementNS(svg.namespaceURI,"path");
  svg.setAttribute("viewBox","0 0 24 24");
  svg.setAttribute("aria-hidden","true");
  path.setAttribute("d",icons[el.dataset.icon]);
  svg.append(path);
  el.prepend(svg);
  if(el.getAttribute("aria-label"))el.title=el.getAttribute("aria-label");
}
