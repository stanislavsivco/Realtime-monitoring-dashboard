import { routes } from './app.routes';

function getChildPaths(): string[] {
    const paths: string[] = [];
    for (const route of routes) {
        if (route.children) {
            for (const child of route.children) {
                if (child.path !== undefined) {
                    paths.push(child.path);
                }
            }
        }
    }
    return paths;
}

describe('routes', () => {
    it('has the device page and no admin page', () => {
        const paths = getChildPaths();
        expect(paths).toContain('devices/:id');
        expect(paths).not.toContain('admin');
    });

    it('sends unknown addresses to the dashboard as the last route', () => {
        const last = routes[routes.length - 1];
        expect(last.path).toBe('**');
        expect(last.redirectTo).toBe('dashboard');
    });
});