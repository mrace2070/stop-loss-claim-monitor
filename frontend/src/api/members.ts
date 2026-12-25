import { api } from './client';

export interface MemberView {
  id: number;
  externalId: string;
  firstName: string | null;
  lastName: string | null;
  dateOfBirth: string | null;
  relationship: string | null;
  createdAt: string | null;
}

export interface MembersPage {
  content: MemberView[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export async function listMembers(
  groupId: number,
  page = 0,
  size = 25,
): Promise<MembersPage> {
  const { data } = await api.get<MembersPage>(`/groups/${groupId}/members`, {
    params: { page, size },
  });
  return data;
}
