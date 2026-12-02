import { createRootRoute, createRoute, createRouter, Outlet } from '@tanstack/react-router';
import { Welcome } from './Welcome';

// Every page sits inside this frame
const rootRoute = createRootRoute({
  component: () => (
    <div className="page">
      <header className="masthead">OfficeAssistant</header>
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
