import { join } from "node:path";
import { app, clipboard, dialog } from "electron";
import { lookupTamaRequest, readTamaToken, syncTamaCheckpoint, TamaSyncError } from "./tama-runtime-sync";

const en = {
  sync: "Sync events", lookup: "Check receipt using copied ID", choose: "Choose your Runtime’s runtime.token file",
  events: "Events read: %s", rebuilt: "The log changed. The view was rebuilt from the start.",
  legacy: "Legacy log. The next sync starts from the beginning.", empty: "No events yet.",
  more: "Select Sync events again to read the next pages.", missing: "This Runtime has no receipt for that ID.",
  pending: "Pending", done: "Receipt confirmed", unknown: "Result uncertain. Check for effects before retrying.",
  replay: "The response is marked as a replay, not a new action.",
  errors: {
    token: "Choose the runtime.token file from your own Runtime’s data folder.",
    auth: "The Runtime rejected the token. Select its current file and try again.",
    connection: "Could not read the Runtime at 127.0.0.1:17755.",
    contract: "The Runtime responded with an unsupported or invalid format.",
    resync: "The log changed again during sync. No new checkpoint was saved.",
    legacy: "This legacy log is too large to verify in a single page. No cursor was saved.",
    id: "Copy the request ID, not the token, before checking its receipt.",
    storage: "The local checkpoint could not be saved.",
  },
};
const pt: typeof en = {
  sync: "Sincronizar eventos", lookup: "Consultar recibo pelo ID copiado", choose: "Selecione o arquivo runtime.token do seu Runtime",
  events: "Eventos lidos: %s", rebuilt: "O log mudou. A visualização foi reconstruída desde o início.",
  legacy: "Log legado. A próxima sincronização começará do início.", empty: "Ainda não há eventos.",
  more: "Selecione Sincronizar eventos novamente para ler as próximas páginas.", missing: "Este Runtime não tem recibo para esse ID.",
  pending: "Pendente", done: "Recibo confirmado", unknown: "Resultado incerto. Confira se houve efeitos antes de tentar de novo.",
  replay: "A resposta é um replay do recibo, não uma nova ação.",
  errors: {
    token: "Selecione runtime.token na pasta de dados do seu Runtime.",
    auth: "O Runtime recusou o token. Selecione o arquivo atual e tente novamente.",
    connection: "Não foi possível ler o Runtime em 127.0.0.1:17755.",
    contract: "O Runtime respondeu em um formato inválido ou não suportado.",
    resync: "O log mudou novamente durante a sincronização. Nenhum novo ponto foi salvo.",
    legacy: "O log legado é grande demais para ser verificado em uma página. Nenhum cursor foi salvo.",
    id: "Copie o ID da requisição, não o token, antes de consultar o recibo.",
    storage: "Não foi possível salvar o ponto de sincronização local.",
  },
};
const zh: typeof en = {
  sync: "同步事件", lookup: "用复制的请求 ID 查询回执", choose: "选择你自己的 Runtime 的 runtime.token 文件",
  events: "已读取事件：%s", rebuilt: "日志已更换，已从头重建视图。",
  legacy: "这是旧版日志。下次同步会从头读取。", empty: "还没有事件。",
  more: "再次选择同步事件，继续读取后续页面。", missing: "这个 Runtime 没有该请求的回执。",
  pending: "处理中", done: "已确认回执", unknown: "结果未确认。重试前，请先核对是否已产生影响。",
  replay: "这是重放的回执，并未重新执行操作。",
  errors: {
    token: "请在你自己的 Runtime 数据目录中选择 runtime.token 文件。",
    auth: "Runtime 拒绝了令牌。请选择当前文件，再试一次。",
    connection: "无法读取 127.0.0.1:17755 上的 Runtime。",
    contract: "Runtime 返回了无效或不支持的格式。",
    resync: "同步时日志又变了，没有保存新的进度。",
    legacy: "旧版日志无法在一页内验证，没有保存进度。",
    id: "请先复制请求 ID，而不是访问令牌。",
    storage: "无法保存本地同步进度。",
  },
};

/** This menu runs wholly in the main process. No IPC, proxy, CORS or renderer credential. */
export function tamaRuntimeMenu(): Electron.MenuItemConstructorOptions {
  const locale = app.getLocale().toLowerCase();
  const t = locale.startsWith("pt") ? pt : locale.startsWith("zh") ? zh : en;
  const title = "TAMA Runtime";
  const cache = join(app.getPath("userData"), "tama-runtime-events.json");
  let tokenPath: string | undefined;
  let busy = false;
  async function lookup(mode: "events" | "receipt"): Promise<void> {
    if (busy) return;
    busy = true;
    try {
      const id = mode === "receipt" ? (await clipboard.readText()).trim() : "";
      if (mode === "receipt" && !/^[A-Za-z0-9._:-]{1,120}$/.test(id)) throw new TamaSyncError("id");
      if (!tokenPath) {
        const selected = await dialog.showOpenDialog({ title: t.choose, properties: ["openFile"] });
        tokenPath = selected.filePaths[0];
        if (selected.canceled || !tokenPath) { tokenPath = undefined; return; }
      }
      // Keep only the selected path in memory; read again to respect rotation or removal.
      const token = await readTamaToken(tokenPath);
      if (id === token) throw new TamaSyncError("id");
      if (mode === "events") {
        const { snapshot, rebuilt } = await syncTamaCheckpoint(cache, token);
        const oldest = Math.max(0, snapshot.cursor - snapshot.tail.length);
        const detail = [rebuilt && t.rebuilt, snapshot.kind === "legacy" && t.legacy,
          snapshot.kind === "empty" && t.empty, snapshot.cursor < snapshot.total && t.more,
          ...snapshot.tail.slice(-12).map((e, i, rows) => {
            const index = oldest + snapshot.tail.length - rows.length + i + 1;
            return `${index}. ${plain(e.kind)} · ${plain(e.task)} ${plain(e.step)}`;
          })].filter(Boolean).join("\n");
        await dialog.showMessageBox({ title, message: t.events.replace("%s", `${snapshot.cursor}/${snapshot.total}`), detail });
      } else {
        const { requests, replay } = await lookupTamaRequest(token, id);
        const lines = requests.map(({ op, state, taskId }) => {
          const status = state === "DONE" ? t.done : state === "PENDING" ? t.pending : t.unknown;
          return `${plain(op)} ${plain(taskId ?? "")}: ${status}`;
        });
        if (replay) lines.push(t.replay);
        await dialog.showMessageBox({ title, message: t.lookup, detail: lines.join("\n") || t.missing });
      }
    } catch (error) {
      const code = error instanceof TamaSyncError ? error.code : "storage";
      if (code === "auth" || code === "token") tokenPath = undefined;
      await dialog.showMessageBox({ title, type: "warning", message: t.errors[code] });
    } finally {
      busy = false;
    }
  }
  return { label: title, submenu: [
    { label: t.sync, click: () => void lookup("events") },
    { label: t.lookup, click: () => void lookup("receipt") },
  ] };
}

function plain(value: string): string {
  // IDs and event kinds, not free-text fields. Remove control and directional characters.
  return value.replace(/[^\w.:-]/g, "_");
}
