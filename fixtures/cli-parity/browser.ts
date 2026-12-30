// 🗺️ Offsets use UTF-16 columns.
function check(fetch: (value: string) => void, code: string) {
  fetch("https://shadowed.example/path");
  eval(code);
}
window.fetch("https://outside.example/service");
new Function("return 1");
setTimeout(() => {}, 1000);
setInterval(value, 100);
