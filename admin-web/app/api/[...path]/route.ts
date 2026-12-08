import { env } from 'cloudflare:workers';
import { handleRequest } from '../../../server/api.mjs';
export const dynamic = 'force-dynamic';
export const GET = (request: Request) => handleRequest(request, env);
export const POST = GET;
