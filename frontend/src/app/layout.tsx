import type { Metadata } from "next";
import "./globals.css";
export const metadata: Metadata = { title: "Channel Allocation Workbench", description: "Eight-week inventory and allocation planning" };
export default function RootLayout({ children }: Readonly<{ children: React.ReactNode }>) {
  return <html lang="en"><body>{children}</body></html>;
}
