/*
 * Public API Surface of api-client.
 * - lib/generated: generated from ../../api/openapi.yaml (npm run generate:api); never edit by hand.
 * - lib/session: hand-written sign-in plumbing shared by both apps (session, interceptor, errors).
 */
export * from './lib/generated';
export * from './lib/session/session';
export * from './lib/session/auth.interceptor';
export * from './lib/session/problem';
