import { readFile, readdir, writeFile } from "node:fs/promises";
import { join } from "node:path";

// Include notices for the production dependency tree in the distributed static site.
const lock = JSON.parse(await readFile("package-lock.json", "utf8"));
const notices = [];
for (const [directory, pkg] of Object.entries(lock.packages)) {
  if (!directory || pkg.dev || pkg.optional) continue;
  const names = await readdir(directory);
  const licenses = names.filter(name => /^(license|licence|copying|notice)(\.|$)/i.test(name));
  const contents = await Promise.all(licenses.map(name => readFile(join(directory, name), "utf8")));
  notices.push([directory.replace(/^.*node_modules\//, "") + " " + pkg.version, pkg.license, ...contents].filter(Boolean).join("\n"));
}
await writeFile("dist/third-party-notices.txt", notices.join("\n\n----------------------------------------\n\n"));
