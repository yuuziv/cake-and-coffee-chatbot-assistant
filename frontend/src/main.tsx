import React from "react";
import ReactDOM from "react-dom/client";
import { RouterProvider } from "react-router/dom";
import { createBrowserRouter } from "react-router";
import { routes } from "./app/routes";
import { CatalogProvider } from "./app/CatalogProvider";
import "@fontsource/be-vietnam-pro/latin-400.css";
import "@fontsource/be-vietnam-pro/vietnamese-400.css";
import "@fontsource/be-vietnam-pro/latin-500.css";
import "@fontsource/be-vietnam-pro/vietnamese-500.css";
import "@fontsource/be-vietnam-pro/latin-600.css";
import "@fontsource/be-vietnam-pro/vietnamese-600.css";
import "@fontsource/vt323/latin-400.css";
import "@fontsource/vt323/vietnamese-400.css";
import "@fontsource/lora/latin-400.css";
import "@fontsource/lora/vietnamese-400.css";
import "./shared/styles/pixel-base.css";
import "./features/catalog/pixel-catalog.css";
import "./features/home/homepage.css";
import "./features/catalog/cozy-menu.css";
import "./features/cozyV2/cozy-v2.css";
import "./features/manager/manager.css";
import "./features/admin/admin.css";
import "./features/audit/audit.css";
import "./app/site-shell.css";

import { installRecoveryLinkCapture } from "./features/auth/recoveryToken";

// Strip one-use URL credentials before any router/session/cart component sees them.
installRecoveryLinkCapture();

const root = document.getElementById("root");
if (!root) throw new Error("Missing application root");

ReactDOM.createRoot(root).render(
  <React.StrictMode>
    <CatalogProvider>
      <RouterProvider router={createBrowserRouter(routes)} />
    </CatalogProvider>
  </React.StrictMode>,
);

import "./features/staff/staff.css";
import "./shared/styles/workspaces.css";
