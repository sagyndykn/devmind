import "@testing-library/jest-dom/vitest";
import { cleanup } from "@testing-library/react";
import { afterEach, vi } from "vitest";
Object.defineProperties(HTMLDialogElement.prototype, {
  showModal: {
    value() {
      this.setAttribute("open", "");
    },
  },
  close: {
    value() {
      this.removeAttribute("open");
    },
  },
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  localStorage.clear();
});
