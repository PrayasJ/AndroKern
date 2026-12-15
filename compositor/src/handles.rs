// SPDX-License-Identifier: GPL-3.0-or-later
//! Thread-safe table of opaque handles handed to Kotlin. Zero is never a valid handle (it means "failed").

use std::collections::HashMap;
use std::sync::{Arc, Mutex};

pub struct HandleTable<T> {
    inner: Mutex<(u64, HashMap<u64, Arc<T>>)>,
}

impl<T> Default for HandleTable<T> {
    fn default() -> Self {
        Self {
            inner: Mutex::new((0, HashMap::new())),
        }
    }
}

impl<T> HandleTable<T> {
    /// Stores `value` and returns its handle (never 0, never reused within a process run).
    pub fn insert(&self, value: Arc<T>) -> u64 {
        let mut g = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        g.0 += 1;
        let id = g.0;
        g.1.insert(id, value);
        id
    }

    pub fn get(&self, id: u64) -> Option<Arc<T>> {
        self.inner
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .1
            .get(&id)
            .cloned()
    }

    pub fn remove(&self, id: u64) -> Option<Arc<T>> {
        self.inner
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .1
            .remove(&id)
    }

    pub fn len(&self) -> usize {
        self.inner.lock().unwrap_or_else(|e| e.into_inner()).1.len()
    }

    pub fn is_empty(&self) -> bool {
        self.len() == 0
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn handles_are_nonzero_unique_and_removable() {
        let t: HandleTable<String> = HandleTable::default();
        let a = t.insert(Arc::new("a".into()));
        let b = t.insert(Arc::new("b".into()));
        assert!(a != 0 && b != 0 && a != b);
        assert_eq!(t.get(a).as_deref().map(String::as_str), Some("a"));
        assert_eq!(t.len(), 2);
        assert!(t.remove(a).is_some());
        assert!(t.get(a).is_none() && t.remove(a).is_none());
        let c = t.insert(Arc::new("c".into()));
        assert!(c != a, "ids are not reused");
        assert!(t.get(0).is_none());
    }

    #[test]
    fn concurrent_inserts_get_distinct_ids() {
        let t = Arc::new(HandleTable::<u32>::default());
        let ids: Vec<u64> = (0..8)
            .map(|i| {
                let t = t.clone();
                std::thread::spawn(move || {
                    (0..100)
                        .map(|j| t.insert(Arc::new(i * 100 + j)))
                        .collect::<Vec<_>>()
                })
            })
            .flat_map(|h| h.join().unwrap())
            .collect();
        let mut s = ids.clone();
        s.sort();
        s.dedup();
        assert_eq!(s.len(), 800);
        assert_eq!(t.len(), 800);
    }
}
