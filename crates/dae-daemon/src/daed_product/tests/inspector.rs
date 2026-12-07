use super::support::FreshProductState;
use super::*;
#[test]
fn inspector_history_is_atomic_versioned_and_bounded() {
    let fixture = FreshProductState::new("inspector-history");
    fixture.seed_selected_resources();
    let request = HttpRequest {
        method: "PATCH".into(),
        path: "/api/routings/1".into(),
        query: HashMap::new(),
        headers: HashMap::new(),
        body: serde_json::to_vec(
            &json!({"routing":"routing { fallback: block }","expectedVersion":1}),
        )
        .unwrap(),
    };
    let response =
        dae_product_control::update_section(fixture.state(), &request, SectionKind::Routing, 1);
    assert_eq!(response.status, 200);
    let stale =
        dae_product_control::update_section(fixture.state(), &request, SectionKind::Routing, 1);
    assert_eq!(stale.status, 409);
    let history =
        dae_product_control::section_history(fixture.state(), SectionKind::Routing, 1, &request);
    assert_eq!(history.status, 200);
    let listed: Value = serde_json::from_slice(&history.body).unwrap();
    assert_eq!(listed["items"].as_array().unwrap().len(), 1);
    assert_eq!(listed["items"][0]["content"], "");
    let mut detail = request.clone();
    detail.query.insert(
        "revision".into(),
        vec![listed["items"][0]["id"].to_string()],
    );
    let history =
        dae_product_control::section_history(fixture.state(), SectionKind::Routing, 1, &detail);
    let value: Value = serde_json::from_slice(&history.body).unwrap();
    assert_eq!(value["items"][0]["content"], "routing { fallback: direct }");
    let conn = fixture.connection();
    assert_eq!(
        conn.query_row("SELECT version FROM routings WHERE id=1", [], |r| r
            .get::<_, i64>(0))
            .unwrap(),
        2
    );
    conn.execute("UPDATE routings SET selected=0 WHERE id=1", [])
        .unwrap();
    assert_eq!(
        dae_product_control::delete_section(fixture.state(), SectionKind::Routing, 1).status,
        200
    );
    assert_eq!(
        conn.query_row(
            "SELECT COUNT(*) FROM app_resource_history WHERE resource_id=1",
            [],
            |r| r.get::<_, i64>(0)
        )
        .unwrap(),
        0
    );
}
