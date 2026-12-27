import { createRootRoute, createRoute, createRouter, Outlet } from '@tanstack/react-router';
import logo from './OfficeFloorLogo.svg';
import { TopBar } from './TopBar';
import { Welcome } from './Welcome';

// Every page sits inside this frame
const rootRoute = createRootRoute({
  component: () => (
    <div className="page">
      <header className="masthead">
        <span className="masthead-title">
          <img src={logo} alt="" />
          Office Assistant
        </span>
        <TopBar />
      </header>
      <main>
        <Outlet />
      </main>
    </div>
  )
});

const welcomeRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  component: Welcome
});

export const router = createRouter({ routeTree: rootRoute.addChildren([welcomeRoute]) });

declare module '@tanstack/react-router' {
  interface Register {
    router: typeof router;
  }
}
