<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset=".github/assets/harmony-smp-logo-dark.svg">
    <img alt="Harmony eDelivery Access - Service Metadata Publisher (SMP)" src=".github/assets/harmony-smp-logo.svg" width="320">
  </picture>
</p>

<div align="center">

### Harmony eDelivery Access - Service Metadata Publisher (SMP)

[![Go to Harmony Community Slack](https://img.shields.io/badge/Go%20to%20Community%20Slack-grey.svg)](https://harmonyedelivery.slack.com/)
[![Get invited](https://img.shields.io/badge/No%20Slack-Get%20invited-green.svg)](https://edelivery.digital/harmony-edelivery-access-community)
[![License badge](https://img.shields.io/badge/license-EUPL-blue.svg)](LICENSE.md)
[![Documentation badge](https://img.shields.io/badge/docs-latest-brightgreen.svg)](https://github.com/nordic-institute/harmony-common/tree/main/doc)
[![Support badge]( https://img.shields.io/badge/support-sof-yellowgreen.svg)](https://edelivery.digital/contact)

</div>

## About the Repository

This repository contains the source code of the SMP component of Harmony eDelivery Access. 

Harmony eDelivery Access by [NIIS](https://niis.org) is a free and actively maintained open-source component for joining one or more eDelivery policy domains.

Harmony SMP is based on the [SMP](https://ec.europa.eu/digital-building-blocks/code/projects/EDELIVERY/repos/smp) open source project by the [European Commission](https://ec.europa.eu/). 

Harmony SMP operators can register their Harmony instance with NIIS. More information about Harmony Product Registration is available on the [Harmony website](https://edelivery.digital/product-registration).

## Documentation

The official Harmony documentation is available in a separate repository that can be found [here](https://github.com/nordic-institute/harmony-common/).

In addition, the following documents that are available on the [SMP release page](https://ec.europa.eu/digital-building-blocks/sites/display/DIGITAL/DomiSMP) are applicable for the Harmony SMP too:

 * Administration Guide 
 * Interface Control Documents
 * Software Architecture Document.

## Build

Harmony SMP can be built using the following command:

    ./mvnw clean install

Unit and integration tests can be skipped using the `skipTests` and `skipITs` properties:

    ./mvnw clean install -DskipTests -DskipITs

Full build instructions are available in the `harmony-common` [repository](https://github.com/nordic-institute/harmony-common/).

## Install and Run

Instructions to install and run Harmony SMP are available in the `harmony-common` [repository](https://github.com/nordic-institute/harmony-common/).
