import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { afterEach, beforeEach, expect, test, vi } from "vitest";
import { App } from "./App";

const sentResponse = () =>
  new Response(JSON.stringify({ sent: true }), { status: 202, headers: { "Content-Type": "application/json" } });
let testAlertResponse: () => Response = sentResponse;

// Mock the API responses so we can drive the UI without a backend.
function mockFetch() {
  return vi.fn(async (url: string) => {
    const path = url.toString();
    const json = (data: unknown) =>
      new Response(JSON.stringify(data), { status: 200, headers: { "Content-Type": "application/json" } });
    if (path.includes("/api/audit/moderators")) return json([{ email: "mod@kuna.org", role: "ADMIN", enabled: true, counts: { SHELTER_CREATE: 2 }, lastActiveAt: "2026-08-20T10:00:00" }]);
    if (path.includes("/api/admins")) return json([{ id: 1, email: "mod@kuna.org", role: "ADMIN", enabled: true }]);
    if (path.includes("/api/audit")) return json([]);
    if (path.includes("/api/alerts/test")) return testAlertResponse();
    return json([]);
  });
}

beforeEach(() => {
  testAlertResponse = sentResponse;
  sessionStorage.setItem("kuna.console.token", "fake-jwt");
  sessionStorage.setItem("kuna.console.role", "SUPERADMIN");
  sessionStorage.setItem("kuna.console.email", "owner@kuna.org");
  vi.stubGlobal("fetch", mockFetch());
});

afterEach(() => {
  sessionStorage.clear();
  vi.unstubAllGlobals();
});

// The bug: switching from the Audit tab (which mounts a useAsync effect) to Moderators crashed the
// panel (blank "blink"). This asserts the switch renders the Moderators content without crashing.
test("switching to the Moderadores tab renders it without blanking", async () => {
  render(<App />);

  // Default super-admin tab is Auditoría.
  expect(await screen.findByText("Auditoría")).toBeTruthy();

  // Click the Moderadores tab.
  fireEvent.click(screen.getByRole("button", { name: "Moderadores" }));

  // The moderators panel must render (its "Nuevo moderador" form + the mocked row), not a blank page.
  await waitFor(() => {
    expect(screen.getByText("Nuevo moderador")).toBeTruthy();
    expect(screen.getByText("mod@kuna.org")).toBeTruthy();
  });
});

test("the Alertas tab sends a test alert and explains a refusal", async () => {
  render(<App />);
  fireEvent.click(await screen.findByRole("button", { name: "Alertas" }));
  fireEvent.click(screen.getByRole("button", { name: "Enviar alerta de prueba" }));
  expect(await screen.findByText(/Prueba enviada/)).toBeTruthy();
  // The button waits out the server's 30 s throttle instead of inviting a 429.
  const again = screen.getByRole("button", { name: /Enviar otra en/ });
  expect(again.getAttribute("aria-disabled")).toBe("true");
  // It keeps focus (aria-disabled), and a click while waiting sends nothing.
  const calls = (fetch as unknown as { mock: { calls: unknown[] } }).mock.calls.length;
  fireEvent.click(again);
  expect((fetch as unknown as { mock: { calls: unknown[] } }).mock.calls.length).toBe(calls);
});

test("a missing FCM credential is named, not shown as a raw error", async () => {
  testAlertResponse = () =>
    new Response(JSON.stringify({ error: { code: "UPSTREAM_UNAVAILABLE", message: "Push is not configured" } }), { status: 503 });
  render(<App />);
  fireEvent.click(await screen.findByRole("button", { name: "Alertas" }));
  fireEvent.click(screen.getByRole("button", { name: "Enviar alerta de prueba" }));
  expect(await screen.findByText(/falta FCM_SERVICE_ACCOUNT/)).toBeTruthy();
});
