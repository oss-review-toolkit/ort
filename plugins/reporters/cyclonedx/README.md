# CycloneDX Reporter

## Property Taxonomy

This table defines the [taxonomy](https://cyclonedx.github.io/cyclonedx-property-taxonomy/) of ORT-specific property names:

| Property Name | Parent Entity | Description | Values |
| ------------- | ------------- | ----------- | ------ |
| `ort:dependencyType` | `component` | The type of dependency in relation to the parent component. | "direct", "transitive" |
| `ort:effectiveLicense` | `component` | The effective license of the component. | Any SPDX expression |
| `ort:metadataOnly` | `component` | Indicates if the component is metadata only. | "true", "false" (default value, omitted) |
| `ort:modified` | `component` | Indicates if the component is modified compared to upstream original. | "true", "false" (default value, omitted) |
| `ort:origin` | `license` | The origin of the license. | "declared license", "detected license", "concluded license" |
