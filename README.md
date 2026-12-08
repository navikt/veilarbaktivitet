# Veilarbaktivitet
Backend applikasjon for aktivitetsplanen. Tilbyr REST tjenester for å hente/opprette/endre aktiviteter.

## Komme i gang

```sh
./gradlew test
```

### Tilgang og kontorsperre
- Aktiviteter som veileder ikke har tilgang til pga kontorsperre vises ikke for veileder
- Hvis bruker er kontorsperret og veileder ikke har tilgang enheten til bruker, har ikke veileder tilgang til å opprette aktiviteter på bruker

Tilgang til enheten til bruker sjekkes via [dab](https://github.com/navikt/dab) `AuthService` sin `harTilgangTilEnhet` som kjører policy-en `NavAnsattTilgangTilNavEnhetPolicyInput` mot [poao-tilgang](https://github.com/navikt/poao-tilgang).

[Policien](https://github.com/navikt/poao-tilgang/blob/main/core/src/main/kotlin/no/nav/poao_tilgang/core/policy/impl/NavAnsattTilgangTilNavEnhetPolicyImpl.kt) sjekker følgende:
- Hvis bruker har admin-rollen returer Permit
- Hvis bruker ikke har tilgang til modia-oppfolging `0000-GA-Modia-Oppfolging` (noen plasser er dette kalt "skrivetilgang"), returner Deny
- Hvis bruker har oppgitt enhet som en AD-gruppe på formen `0000-GA-ENHET_<enhetId>` returner Permit, hvis ikke returner Deny


## AsyncAPI-dokumentasjon

- [Aktivitetskort as a service (AkaaS)](https://navikt.github.io/veilarbaktivitet/aktivitetskortV1/)
- [Siste aktivitet hendelse](https://navikt.github.io/veilarbaktivitet/sisteAktivitetHendelseV1/) – oppsummering av møter og samtalereferat på `dab.siste-aktivitet-hendelse-v1`.

Kildene og JSON Schema ligger i [src/main/resources/schemas](src/main/resources/schemas).
Dokumentasjon og skjemaer publiseres til GitHub Pages ved endringer på `main`.

## Backfill av siste kontaktpunkt

Backfill aktiveres med `BACKFILL_SISTE_KONTAKTPUNKT_ENABLED=true` etter at Flyway-migreringene er kjørt.
Jobben kjører hvert 15. minutt, med batcher på 500 og et tidsbudsjett på ni minutter per kjøring.
Den behandler personer under aktiv oppfølging som har gjeldende, ikke-historiske møter eller samtalereferater.

For hver person fylles manglende fremtidige, ikke-avbrutte møter i `planlagte_moter`,
en oppsummering lagres i eksisterende Kafka-outbox, og perioden markeres som fullført i
`siste_kontaktpunkt_backfill`. Alt gjøres i samme transaksjon. Eksisterende køoppføringer overskrives ikke.
Fullført betyr lagret i outbox, ikke nødvendigvis levert til Kafka.

Feilende personer forsøkes igjen ved neste kjøring. Fremdriften overlever omstarter,
og en ny oppfølgingsperiode kan behandles selv om personen er backfillet tidligere.
Perioder som er avsluttet eller erstattet ved kontrollen, hoppes over.
Backfill tar ikke eksplisitte radlåser på aktiviteter eller oppfølgingsperioder.
Brukeroppdateringer prioriteres, selv om samtidige endringer eller periodeavslutning kan gi
et utdatert øyeblikksbilde i backfill.
Ingen datogrense på siste aktivitetsendring brukes.

Når backfill er ferdig, deaktiveres jobben ved å fjerne miljøvariabelen eller sette den til `false`.
Den midlertidige jobben og fremdriftstabellen kan deretter fjernes i en egen endring.

## Kontakt og spørsmål
Opprett en issue i GitHub for eventuelle spørsmål. 
