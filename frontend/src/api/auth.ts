import { api } from './client';

export interface LoginResponse {
  token: string;
  email: string;
  role: 'ANALYST' | 'BROKER';
}

export interface MeResponse {
  email: string;
  role: 'ANALYST' | 'BROKER';
  groups: number[];
}

export async function loginRequest(email: string, password: string): Promise<LoginResponse> {
  const { data } = await api.post<LoginResponse>('/auth/login', { email, password });
  return data;
}

export async function fetchMe(): Promise<MeResponse> {
  const { data } = await api.get<MeResponse>('/me');
  return data;
}
