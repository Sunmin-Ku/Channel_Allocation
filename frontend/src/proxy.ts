import { timingSafeEqual } from "node:crypto";
import { NextRequest, NextResponse } from "next/server";

export function proxy(request: NextRequest) {
  if (process.env.WORKBENCH_CLOUD_ORIGIN !== "true") return NextResponse.next();

  const expected = Buffer.from(process.env.ORIGIN_SECRET ?? "");
  const supplied = Buffer.from(request.headers.get("x-workbench-origin") ?? "");
  if (expected.length < 32 || supplied.length !== expected.length || !timingSafeEqual(supplied, expected)) {
    return new NextResponse("Forbidden", { status: 403 });
  }
  const headers = new Headers(request.headers);
  if (!request.nextUrl.pathname.startsWith("/api/")) headers.delete("x-workbench-origin");
  return NextResponse.next({ request: { headers } });
}
