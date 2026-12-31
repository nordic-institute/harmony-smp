# Changelog

All notable changes to the Harmony SMP are documented in this file.

## [Unreleased]

- To be filled in

## [2.2.2] - 2026-05-22

- NEDS-257: Merge DomiSMP 5.1.2 into Harmony SMP code base
- NEDS-257: Update dependencies with known vulnerabilities

## [2.2.1] - 2025-08-07

- NEDS-215: Merge DomiSMP 5.1.1 into Harmony SMP code base
- NEDS-219: Update ServiceMetadata to use ID instead of ServiceID (still supported, but deprecated) for the OASIS Service Metadata Publishing (SMP) Version 2.0 specification compliance

## [2.2.0] - 2025-02-03

- NEDS-194: Merge DomiSMP 5.1.0 into Harmony SMP code base
- NEDS-201: Ubuntu 24.04 support

## [2.1.1] - 2023-11-24

- NEDS-164: Merge DomiSMP 5.0.1 into Harmony SMP code base

## [2.1.0] - 2023-08-17

- NEDS-134: SMP: Support Ubuntu 22.04

## [2.0.0] - 2023-08-09

- NEDS-127: Merge DomiSMP 5.0 into Harmony SMP code base.
- NEDS-128: Run the SMP on Java 11.
- NEDS-129: Support using a remote database.
- NEDS-130: Support configuring the database schema name.
- NEDS-132: Resolve issues that were detected during eDelivery conformance tests.

## [1.4.0] - 2023-01-23

- NEDS-101: Merge changes from SMP 4.2 into Harmony SMP. [More information](https://ec.europa.eu/digital-building-blocks/sites/display/DIGITAL/SMP+-+v4.2).
- NEDS-101: Update Harmony SMP properties. [More information](https://ec.europa.eu/digital-building-blocks/code/projects/EDELIVERY/repos/smp/browse/changelog.txt?at=refs%2Ftags%2F4.2).
- NEDS-101: Divide Access Point and SMP debian build jobs.
- NEDS-101: Implement database migrations using Liquibase for Harmony SMP.
- NEDS-101: Replace Log4j with Logback.
- NEDS-101: Update the Harmony SMP 3rd party dependencies.

## [1.3.1] - 2022-11-15

- Released with the same version number as the Access Point. No change to the SMP.

## [1.3.0] - 2022-10-22

- Released with the same version number as the Access Point. No change to the SMP.

## [1.2.0] - 2022-05-10

- NEDS-87: Make the Harmony SMP HTTPS port configurable during the installation process.
- NEDS-93: Update the Harmony SMP 3rd party dependencies.

## [1.1.0] - 2022-02-17

- NEDS-25: Add support for upgrading SMP using package manager.
- NEDS-33: Conduct European Commission eDelivery AS4 and SMP conformance testing for Access Point and SMP.
- NEDS-74: Change SMP sign and TLS key size from 3096 to 3072.
- NEDS-80: Update SMP error messages so that they don't disclose excessive or sensitive information.
- NEDS-82: Create and configure TLS truststore "/etc/harmony-smp/tls-trustore.jks" during fresh SMP installation.
- NEDS-85: Create a changelog document.

## [1.0.0] - 2021-12-17

- NEDS-21: Implement Debian packaging for the Harmony SMP component.
- NEDS-29: Add relevant metadata to the Harmony SMP package.
- NEDS-32: Create installation manual for the Harmony SMP component.
- NEDS-53: Add licensing information to the Harmony Access Point and SMP web interfaces.
- NEDS-54: Modify default property values so that the correctly point to the Harmony product and support.
- NEDS-59: Add documentation on how to configure the Harmony Access Point and SMP components for dynamic discovery.
- NEDS-65: Customise the look and feel of Harmony components web interfaces so that they match the branding.

[unreleased]: https://github.com/nordic-institute/harmony-smp/compare/harmony-v2.2.2...HEAD
[2.2.2]: https://github.com/nordic-institute/harmony-smp/compare/harmony-v2.2.1...harmony-v2.2.2
[2.2.1]: https://github.com/nordic-institute/harmony-smp/compare/harmony-v2.2.0...harmony-v2.2.1
[2.2.0]: https://github.com/nordic-institute/harmony-smp/compare/harmony-v2.1.1...harmony-v2.2.0
[2.1.1]: https://github.com/nordic-institute/harmony-smp/compare/harmony-v2.1.0...harmony-v2.1.1
[2.1.0]: https://github.com/nordic-institute/harmony-smp/compare/harmony-v2.0.0...harmony-v2.1.0
[2.0.0]: https://github.com/nordic-institute/harmony-smp/compare/harmony-v1.4.0...harmony-v2.0.0
[1.4.0]: https://github.com/nordic-institute/harmony-smp/compare/harmony-v1.3.1...harmony-v1.4.0
[1.3.1]: https://github.com/nordic-institute/harmony-smp/compare/harmony-v1.3.0...harmony-v1.3.1
[1.3.0]: https://github.com/nordic-institute/harmony-smp/compare/harmony-v1.2.0...harmony-v1.3.0
[1.2.0]: https://github.com/nordic-institute/harmony-smp/compare/harmony-v1.1.0...harmony-v1.2.0
[1.1.0]: https://github.com/nordic-institute/harmony-smp/compare/harmony-v1.0.0...harmony-v1.1.0
[1.0.0]: https://github.com/nordic-institute/harmony-smp/releases/tag/harmony-v1.0.0
