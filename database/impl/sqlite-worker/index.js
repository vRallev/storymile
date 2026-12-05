export default function createDatabaseWorker() {
  const worker = new Worker(new URL("./worker.js", import.meta.url), { type: "module" });
  if (!import.meta.webpack) {
    // Module workers cannot read the page's import map. Resolve SQLite before the first request.
    worker.postMessage({ sqliteModuleUrl: import.meta.resolve("@sqlite.org/sqlite-wasm") });
  }
  return worker;
}
