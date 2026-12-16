import { supportCredentials } from "../api/support-credentials";

it("refuses missing bypass credentials", async () => {
  // Given
  const getCredentials = jest.fn().mockResolvedValue(undefined);

  // When
  const attempt = supportCredentials(true, getCredentials);

  // Then
  await expect(attempt).rejects.toMatchObject({ status: 401 });
});
