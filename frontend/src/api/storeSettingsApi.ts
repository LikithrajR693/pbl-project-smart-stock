import { request } from "./stockApi";

export interface StoreSettings {
  id: number;
  name: string;
  addressLine: string | null;
  city: string | null;
  district: string | null;
  state: string | null;
  postalCode: string | null;
  country: string;
  latitude: number | null;
  longitude: number | null;
  timezone: string;
  currency: string;
  taxRatePercent: number;
}

export type StoreSettingsInput = Omit<StoreSettings, "id">;

export function getStoreSettings(storeId: number, signal?: AbortSignal): Promise<StoreSettings> {
  return request(`/api/stores/${storeId}/settings`, { signal });
}

export function updateStoreSettings(storeId: number, settings: StoreSettingsInput): Promise<StoreSettings> {
  return request(`/api/stores/${storeId}/settings`, { method: "PUT", body: settings });
}
