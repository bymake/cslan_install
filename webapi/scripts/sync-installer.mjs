// 把 installer/ 的构建产物同步到 public/ 根目录，供 Worker 在站点根路径直接托管。
// 只清理安装页自己的产物（index.html、assets/、favicon.svg，以及早期版本留下的 public/install/），
// 绝不会碰 public/ 下的 APK 等其他文件。
import { cp, rm, readdir, stat } from "node:fs/promises";
import { existsSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const source = join(root, "installer", "dist");
const target = join(root, "public");

if (!existsSync(source)) {
  console.error(`缺少构建产物：${source}，请先在 installer/ 执行 npm run build。`);
  process.exit(1);
}

// 安装页产物清单：只删这些，public/ 里的 APK 等其他文件原样保留。
const OWNED = ["index.html", "assets", "favicon.svg", "install"];
for (const name of OWNED) {
  await rm(join(target, name), { recursive: true, force: true });
}

// dist/apps 仅用于本地 vite 预览；线上由 Worker 动态生成 /apps/app.json。
for (const name of await readdir(source)) {
  if (name === "apps") continue;
  const from = join(source, name);
  const to = join(target, name);
  if ((await stat(from)).isDirectory()) {
    await cp(from, to, { recursive: true });
  } else {
    await cp(from, to);
  }
}

const files = [];
async function walk(dir, prefix = "") {
  for (const name of await readdir(dir)) {
    const full = join(dir, name);
    const info = await stat(full);
    if (info.isDirectory()) {
      await walk(full, `${prefix}${name}/`);
    } else {
      files.push(`${prefix}${name} (${info.size} B)`);
    }
  }
}
await walk(target);
console.log(`已同步 ${files.length} 个文件到 public/：`);
for (const line of files) console.log(`  ${line}`);
