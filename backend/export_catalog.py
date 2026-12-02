"""Refresh the Android offline snapshot from the configured SQLite catalog."""

import json

from . import store


def main():
    with store.open_database(store.database_path()) as database:
        guide = store.guide_map(database)
        if guide is None:
            raise RuntimeError("The catalog has no map")
        catalog = {f"{store.API_PREFIX}/map": guide}
        for marker in guide["markers"]:
            row = store.monument_row(database, marker["id"])
            card = store.monument_card(database, row)
            catalog[card["card"]] = card
            catalog[card["comparison"]] = store.comparison(database, row)
            catalog[card["ar"]] = store.ar_guide(database, row)
            sources = store.monument_sources(database, row["id"])
            if sources:
                catalog[card["source"]] = sources[0]
            if card["detailQuest"]:
                catalog[card["detailQuest"]] = store.detail_quest(database, row)
    path = store.PROJECT_ROOT / "backend/catalog.json"
    path.write_text(json.dumps(catalog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
