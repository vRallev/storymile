if (config.devServer && process.env.STORYMILE_RUN_FRESH === 'true') {
  // Open the reset URL on the same origin as a normal development launch.
  const resetPath = `/__storymile_fresh/${require('node:crypto').randomUUID()}`;
  config.devServer.open = [resetPath];
  let resetPending = true;

  config.devServer.setupMiddlewares = (middlewares) => {
    middlewares.unshift({
      name: 'storymile-fresh',
      middleware(request, response, next) {
        if (request.method !== 'GET' || request.url !== resetPath) {
          next();
          return;
        }
        // The browser clears site data before it follows the redirect into the app.
        if (resetPending) {
          response.setHeader('Clear-Site-Data', '"cache", "storage"');
          resetPending = false;
        }
        response.writeHead(303, { 'Cache-Control': 'no-store', Location: '/' });
        response.end();
      },
    });
    return middlewares;
  };
}
