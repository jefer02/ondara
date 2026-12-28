// node-fetch 2 no trae tipos; basta con lo que usa el servicio.
declare module 'node-fetch' {
  const fetch: (url: any, init?: any) => Promise<any>;
  export default fetch;
  export const Request: any;
  export const Response: any;
  export const Headers: any;
}
