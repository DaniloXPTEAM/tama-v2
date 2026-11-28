import { act, create, type ReactTestRenderer } from "react-test-renderer";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { api } from "../api";
import { setLocaleSetting } from "../i18n";
import type { PdfPage } from "../types";
import { FileViewer } from "./FileViewer";

const pdf = "attachments/Revisão #1.PDF";
const onClose = () => {};
let viewer: ReactTestRenderer;

function button(name: string) {
  const match = viewer.root.findAllByType("button").find(
    (node) => (node.props["aria-label"] ?? node.props.children) === name,
  );
  if (!match) throw new Error(`No button: ${name}`);
  return match;
}

function open(path = pdf) {
  act(() => { viewer = create(<FileViewer path={path} onClose={onClose} />); });
}

function pageText() {
  return viewer.root.findByType("pre").props.children;
}

beforeEach(() => {
  setLocaleSetting("en");
  vi.stubGlobal("IS_REACT_ACT_ENVIRONMENT", true);
  vi.stubGlobal("window", {
    location: { href: "https://runtime.example/" },
    addEventListener: () => {},
    removeEventListener: () => {},
  });
});

afterEach(() => {
  if (viewer) act(() => viewer.unmount());
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe("the PDF file viewer", () => {
  it("keeps the original and download, jumps directly to a later page and explains empty or capped text", async () => {
    const load = vi.spyOn(api, "pdfPage").mockImplementation(async (_path, page) => ({
      page,
      pages: 61,
      text: page === 1 ? "Cover" : page === 61 ? "Use <b>as written</b>" : "",
      truncated: page === 61,
    }));
    open();
    expect(viewer.root.findByType("iframe").props.src).toBe("/api/files/attachments/Revis%C3%A3o%20%231.PDF");
    expect(load).not.toHaveBeenCalled();
    await act(async () => button("Page text").props.onClick());
    expect(pageText()).toBe("Cover");
    expect(button("Previous page").props.disabled).toBe(true);
    expect(viewer.root.findAllByType("iframe")).toHaveLength(0);
    expect(viewer.root.findByProps({ "aria-label": "Download" }).props.href).toContain("?download=1");

    const submit = () => viewer.root.findByType("form").props.onSubmit({ preventDefault: () => {} });
    act(() => viewer.root.findByType("input").props.onChange({ target: { value: "62" } }));
    act(submit);
    expect(load).toHaveBeenCalledTimes(1);
    act(() => viewer.root.findByType("input").props.onChange({ target: { value: "61" } }));
    await act(async () => submit());
    expect(load).toHaveBeenLastCalledWith(pdf, 61, expect.any(AbortSignal));
    expect(pageText()).toBe("Use <b>as written</b>");
    expect(viewer.root.findAllByType("b")).toHaveLength(0);
    expect(viewer.root.findAllByType("p").map((p) => p.props.children)).toContain("Only the start of this page's text is shown.");
    expect(button("Next page").props.disabled).toBe(true);

    await act(async () => button("Previous page").props.onClick());
    expect(viewer.root.findAllByType("pre")).toHaveLength(0);
    expect(viewer.root.findByType("p").props.children).toBe("This page has no text layer. Open the original PDF to view it.");
    act(() => button("Original PDF").props.onClick());
    expect(viewer.root.findAllByType("iframe")).toHaveLength(1);
  });

  it("ignores a late page and aborts a pending request when switching documents", async () => {
    let oldReply!: (page: PdfPage) => void;
    const slowPage = new Promise<PdfPage>((resolve) => { oldReply = resolve; });
    const load = vi.spyOn(api, "pdfPage").mockImplementation((_path, page) => {
      if (page === 2) return slowPage;
      if (page === 4) return new Promise(() => {});
      return Promise.resolve({ page, pages: 4, text: `Page ${page}`, truncated: false });
    });
    open();
    await act(async () => button("Page text").props.onClick());
    act(() => button("Next page").props.onClick());
    const oldSignal = load.mock.calls[1][2];
    await act(async () => button("Next page").props.onClick());
    expect(oldSignal?.aborted).toBe(true);
    await act(async () => oldReply({ page: 2, pages: 4, text: "Stale page", truncated: false }));
    expect(pageText()).toBe("Page 3");

    act(() => button("Next page").props.onClick());
    const pendingSignal = load.mock.calls[3][2];
    act(() => viewer.update(<FileViewer path="other.pdf" onClose={onClose} />));
    expect(pendingSignal?.aborted).toBe(true);
    expect(viewer.root.findByType("iframe").props.title).toBe("other.pdf");
  });

  it("reports failure, keeps the original available and can retry the same page", async () => {
    const load = vi.spyOn(api, "pdfPage")
      .mockRejectedValueOnce(new Error("This PDF is password-protected."))
      .mockResolvedValueOnce({ page: 1, pages: 1, text: "Replacement file", truncated: false });
    open();
    await act(async () => button("Page text").props.onClick());
    const [message] = viewer.root.findByProps({ role: "alert" }).children;
    expect(typeof message === "object" && message.findByType("div").props.children).toBe(
      "Could not load the file: This PDF is password-protected.",
    );
    expect(button("Original PDF")).toBeDefined();
    await act(async () => viewer.root.findByType("form").props.onSubmit({ preventDefault: () => {} }));
    expect(load).toHaveBeenCalledTimes(2);
    expect(pageText()).toBe("Replacement file");
  });
});
