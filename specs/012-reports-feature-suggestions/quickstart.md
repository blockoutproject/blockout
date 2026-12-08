# Quickstart: Verify support requests

Follow the [local setup](../../README.md#local-development) and [repository checks](../../README.md#verification). Use fictional contact information, descriptions and images. The [specification](spec.md) defines accepted input and the [contract](contracts/README.md) defines multipart submission.

## Essential scenarios

- Submit a fictional request as a guest and as a signed-in user. Exercise invalid input and global access refusal.
- Attach several images, then replace or remove one. Check that the form keeps its other fields after an attachment refusal.
- Simulate an incomplete submission and a lost response. Verify that the draft stays editable and a new send requires explicit action.

## Owner-integrated form and admission (US1)

Check that the draft survives an ordinary account read or recoverable failure. On an account replacement, confirm that the old draft and its pending response cannot affect the new visit.

## Native attachments and current-visit lifetime

On a compatible native client, use the actual picker and submit fictional files to a local server with provider effects controlled. Include a picker cancellation and leaving the form while a send is pending.

## Complete-receipt backend

Use the existing support tests to exercise validation, multipart binding and complete receipt. An attachment failure or unconfirmed completion must leave the result unavailable for a success confirmation.

## Explicit mobile submission

Delay the local response, verify that the form prevents a second send, and exercise the close confirmation. After failure, edit the retained draft and retry explicitly.

## Private-provider qualification matrix

Use an authorized isolated destination with fictional submissions for provider qualification. Verify private access to the completed request and attachments in the actual provider. Keep the provider setup and evidence in the private operating guide.
