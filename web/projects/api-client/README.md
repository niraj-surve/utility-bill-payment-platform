# api-client

The typed client for the BillPay REST API, **generated** from `api/openapi.yaml` by
[ng-openapi-gen](https://github.com/cyclosproject/ng-openapi-gen). Never edit `src/lib/generated` by hand.

```bash
npm run generate:api      # after changing api/openapi.yaml
```

Each endpoint is a function (`login`, `listBills`, ...) called through the `Api` service:

```ts
const api = inject(Api);
api.invoke(listBills, { id: accountId }).subscribe(bills => ...);
```

CI regenerates the client and fails if the result differs from what is committed, so the
contract and the client can never drift apart.
