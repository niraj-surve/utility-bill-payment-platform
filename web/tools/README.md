# Tools

- `ng-openapi-gen.json`: settings for generating `projects/api-client` from `../api/openapi.yaml`.
  Run `npm run generate:api`. CI regenerates the client and fails the build if the contract and
  the committed client drift apart.
