import { defineConfig } from "orval";

const singleImage = {
  formData: {
    path: "src/shared/api/image-form-data.ts",
    name: "imageFormData",
  },
};

const repeatedImages = {
  formData: {
    path: "src/shared/api/repeated-image-form-data.ts",
    name: "repeatedImageFormData",
  },
};

const blobResponse = { requestOptions: { responseType: "blob" } };

/** Generates all active mobile consumers from the same bundled contract as the server. */
export default defineConfig({
  mobile: {
    input: "../../contracts/http/.generated/mobile.yaml",
    output: {
      target: ".generated/mobile.ts",
      client: "react-query",
      httpClient: "fetch",
      schemas: { path: ".generated/schemas", type: "zod", mode: "single" },
      clean: true,
      override: {
        operations: {
          setClubPresentation: singleImage,
          setTeamPresentation: singleImage,
          createDivision: singleImage,
          setDivisionPresentation: singleImage,
          changeAccountProfile: singleImage,
          createSupportRequest: repeatedImages,
          saveAnnouncementDraft: repeatedImages,
          publishAnnouncement: repeatedImages,
          changeAnnouncement: repeatedImages,
          getAnnouncementImage: blobResponse,
          getOperatorAnnouncementImage: blobResponse,
          getClubLogo: blobResponse,
          getTeamLogo: blobResponse,
          getDivisionLogo: blobResponse,
          getMatchDocument: blobResponse,
          getAccountPhoto: blobResponse,
        },
        mutator: { path: "src/shared/api/api-fetch.ts", name: "apiFetch" },
        includeSchemaInArguments: true,
        zod: { generateEachHttpStatus: true, generate: { query: true } },
        fetch: {
          runtimeValidation: true,
          includeHttpResponseReturnType: false,
        },
      },
    },
  },
});
