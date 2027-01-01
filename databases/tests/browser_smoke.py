"""Real Chromium acceptance on a disposable fixture, through the packaged production JAR."""

import os
import re
import sys
import uuid
from pathlib import Path

from fixture_support import (
    BASE,
    admin_token,
    assert_consistent,
    eventually,
    open_fixture,
    require,
    wait_clean,
)
from playwright.sync_api import expect, sync_playwright
from smoke import call

ARTIFACTS = Path("test-evidence")
PASSWORD = "Browser-fixture-only!"


def sign_in(page, username, password):
    page.goto(BASE + "/login")
    page.get_by_label("Username", exact=True).fill(username)
    page.get_by_label("Password", exact=True).fill(password)
    page.get_by_role("button", name="Log in", exact=True).click()
    expect(page).to_have_url(BASE + "/account")
    expect(page.get_by_role("heading", name="My account")).to_be_visible()


def run(db, graph, browser):
    admin = admin_token(call, db)
    username = "browser_" + uuid.uuid4().hex[:12]
    title = "Browser fixture " + uuid.uuid4().hex[:8]
    context = browser.new_context(viewport={"width": 1440, "height": 900})
    page = context.new_page()
    page.set_default_timeout(30_000)
    errors = []
    page.on("pageerror", lambda error: errors.append(str(error)))
    try:
        # Production packaging: actual HTML, static assets and deep-link refresh.
        response = page.goto(BASE + "/movies/1")
        require(response.status == 200, "Production SPA deep link failed")
        expect(
            page.get_by_role("heading", name=re.compile("First Film"))
        ).to_be_visible()
        page.reload()
        expect(
            page.get_by_role("heading", name=re.compile("First Film"))
        ).to_be_visible()
        require(
            page.request.get(BASE + "/v3/api-docs").status == 404,
            "OpenAPI exposed in prod",
        )
        page.goto(BASE + "/insights")
        expect(page).to_have_url(BASE + "/login")
        print(
            "PASS production SPA, guest route guard and disabled API docs", flush=True
        )

        page.goto(BASE + "/register")
        page.get_by_label("Username", exact=True).fill(username)
        page.get_by_label("Password", exact=True).fill(PASSWORD)
        page.get_by_label("Confirm password", exact=True).fill(PASSWORD)
        page.get_by_role("button", name="Create account", exact=True).click()
        expect(page).to_have_url(BASE + "/account")
        expect(page.get_by_role("heading", name="My account")).to_be_visible()
        user = db.users.find_one({"username": username})
        require(user and user["role"] == "USER", "Registration did not persist")
        uid = user["_id"]
        wait_clean(db, graph)
        page.goto(BASE + "/movies/1")
        # Rating state is controlled by React and refreshed after the asynchronous PUT.
        # check() asserts immediately after clicking, before the server result arrives.
        rating = page.get_by_role("radio", name="4.5 out of 5 stars", exact=True)
        with page.expect_response(
            lambda response: response.url == BASE + "/api/users/me/ratings/1"
            and response.request.method == "PUT"
        ) as pending:
            rating.click()
        require(pending.value.ok, "Rating request failed")
        expect(rating).to_be_checked()
        expect(page.get_by_role("button", name="Remove rating")).to_be_visible()
        page.get_by_role("button", name="Add to watchlist").click()
        expect(page.get_by_role("button", name="In your watchlist")).to_be_visible()
        page.screenshot(path=str(ARTIFACTS / "viewer-movie.png"))
        wait_clean(db, graph)
        assert_consistent(db, graph)
        page.goto(BASE + "/admin")
        expect(page.get_by_role("alert")).to_have_text(
            "You do not have permission to access this page."
        )
        print("PASS viewer registration, rating, watchlist and admin guard", flush=True)

        call("PUT", f"/admin/users/{uid}/role", {"role": "ANALYST"}, admin)
        page.get_by_role("button", name="Log out", exact=True).click()
        sign_in(page, username, PASSWORD)
        page.goto(BASE + "/insights")
        expect(page.get_by_role("heading", name="Insights", exact=True)).to_be_visible()
        page.screenshot(path=str(ARTIFACTS / "analyst-insights.png"))
        page.goto(BASE + "/talent")
        expect(page.get_by_role("heading", name="Talent performance")).to_be_visible()
        expect(
            page.get_by_role("heading", name="Casting suggestions", exact=False)
        ).to_be_visible()
        page.get_by_label("Search a director").fill("Person 1")
        panel = page.locator(".casting-panel")
        panel.get_by_role("button", name="Search", exact=True).click()
        panel.get_by_role("button", name=re.compile("nm0000001")).click()
        panel.get_by_role("button", name="Fewer shared co-stars").click()
        expect(panel.get_by_role("link", name="Person 4")).to_be_visible()
        page.set_viewport_size({"width": 390, "height": 844})
        page.goto(BASE + "/")
        expect(page.get_by_role("link", name="Catalogue", exact=True)).to_be_visible()
        page.screenshot(path=str(ARTIFACTS / "mobile-catalogue.png"))
        page.set_viewport_size({"width": 1440, "height": 900})
        page.goto(BASE + "/account")
        page.get_by_role("button", name="Delete account", exact=True).click()
        dialog = page.get_by_role("dialog")
        expect(dialog).to_be_visible()
        dialog.get_by_role("button", name="Cancel").click()
        expect(dialog).not_to_be_visible()
        page.get_by_role("button", name="Delete account", exact=True).click()
        dialog.get_by_role("button", name="Delete account", exact=True).click()
        expect(page).to_have_url(BASE + "/")
        wait_clean(db, graph)
        require(
            db.users.find_one({"_id": uid}) is None, "Browser delete did not persist"
        )
        print(
            "PASS analyst pages, mobile viewport and account-delete confirmation",
            flush=True,
        )

        # Create a disposable film; exercise the real cast picker and exact-title modal.
        sign_in(page, os.environ["ADMIN_USERNAME"], os.environ["ADMIN_PASSWORD"])
        page.goto(BASE + "/admin/movies/new")
        page.get_by_label("Title *", exact=True).fill(title)
        page.get_by_label("Release year").fill("2026")
        page.get_by_label("Runtime (min)").fill("100")
        page.get_by_label("Genres").select_option("Drama")
        page.get_by_label("Search people to add to cast or directors").fill("Person 4")
        person = (
            page.get_by_role("region", name="Person search results")
            .get_by_role("listitem")
            .filter(has_text="nm0000004")
        )
        person.get_by_role("button", name="+ Add as ACTOR", exact=True).click()
        expect(person.get_by_role("button", name="Added (ACTOR)")).to_be_disabled()
        page.get_by_role("button", name="+ Create movie", exact=True).click()
        expect(page).to_have_url(BASE + "/admin")
        wait_clean(db, graph)
        movie = db.movies.find_one({"title": title})
        require(
            movie and movie["movieRoles"][0]["personId"] == "nm0000004",
            "Cast picker did not persist",
        )
        # Catalogue reads may use a secondary. Reload until the new movie is visible.
        eventually(
            lambda: any(
                m["id"] == movie["_id"] for m in call("GET", "/movies?size=20")
            ),
            label="new movie visible in nearest catalogue read",
        )
        page.reload()
        page.get_by_role("button", name="Delete " + title, exact=True).click()
        dialog = page.get_by_role("dialog")
        confirm = dialog.get_by_role("button", name="Delete movie", exact=True)
        expect(confirm).to_be_disabled()
        dialog.get_by_placeholder(title).fill("wrong")
        expect(confirm).to_be_disabled()
        dialog.get_by_placeholder(title).fill(title)
        expect(confirm).to_be_enabled()
        page.screenshot(path=str(ARTIFACTS / "admin-delete-modal.png"))
        confirm.click()
        expect(dialog).not_to_be_visible()
        wait_clean(db, graph)
        require(
            db.movies.find_one({"_id": movie["_id"]}) is None,
            "Movie deletion did not persist",
        )
        page.goto(BASE + "/admin/operations")
        expect(page.get_by_role("heading", name="System health")).to_be_visible()
        page.screenshot(path=str(ARTIFACTS / "admin-operations.png"))
        require(not errors, f"Uncaught browser errors: {errors}")
        assert_consistent(db, graph)
        print(
            "PASS admin cast picker, modal, delete, operations and final consistency",
            flush=True,
        )
    except Exception:
        try:
            page.screenshot(path=str(ARTIFACTS / "browser-failure.png"))
        except Exception as error:
            print(f"Failure screenshot unavailable: {error}", file=sys.stderr)
        try:
            # Remove only this run's entities through the real application API.
            # open_fixture already verified the dedicated synthetic database.
            created_movie = db.movies.find_one({"title": title})
            if created_movie:
                require(created_movie["_id"] not in {1, 2, 3, 4}, "Refusing fixture-film deletion")
                call("DELETE", f"/admin/movies/{created_movie['_id']}", token=admin)
            if db.users.find_one({"username": username}):
                auth = call("POST", "/auth/login", {"username": username, "password": PASSWORD})
                call("DELETE", "/users/me", token=auth["token"])
            wait_clean(db, graph)
            assert_consistent(db, graph)
        except Exception as error:
            print(f"Browser fixture cleanup failed: {error}", file=sys.stderr)
        raise
    finally:
        context.close()


if __name__ == "__main__":
    ARTIFACTS.mkdir(exist_ok=True)
    client, db, graph = open_fixture()
    try:
        with sync_playwright() as playwright:
            browser = playwright.chromium.launch()
            try:
                run(db, graph, browser)
            finally:
                browser.close()
    finally:
        graph.close()
        client.close()
