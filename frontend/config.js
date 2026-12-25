const hostname = window.location.hostname;
export const API = Object.freeze({
  auth: `http://${hostname}:3000`,
  product: `http://${hostname}:3001`,
  order: `http://${hostname}:3002`,
  reporting: `http://${hostname}:3003`
});
